# Embedded classloader spike

Measured on 2026-11-18, starting from `b313808` (master). This is a disposable research harness, not the server migration. No production modules were changed.

**Recommendation:** proceed with the proposed server without Spring/JPA on Java 25+, keep one server/native classloader for the plugin lifetime, use selective child-first loading for private server libraries, and delegate SQLite and the common lifecycle API to the plugin's parent chain. Budget native memory separately from `-Xmx`. These dependency and memory results apply to the minimal replacement stack tested here, not today's Spring/Hibernate server.

## 1. Native extraction and loading inside Mindustry

**Ran: yes, successfully on Linux x86_64.** A Mindustry v159 server hosted `Shattered` in sandbox mode on a Boat VM. The plugin downloaded `nohorny-natives:0.1.0` and the server dependencies during `init`'s worker, then loaded the server implementation in a child `URLClassLoader` whose parent was the spike plugin's actual Mindustry loader. The lifecycle interface lived only in the plugin jar, standing in for `nohorny-common`.

Commands, run in the VM:

```sh
JAVA_HOME=~/work/nohorny-spike/jdk bash build.sh
JAVA_HOME=~/work/nohorny-spike/jdk bash run.sh present
```

Evidence in [present.log](evidence/present.log):

```text
SPIKE JVM 25.0.5+8-LTS ... hosted=true pluginLoader=mindustry.core.Platform$1@70956750 parent=mindustry.mod.ModClassLoader@74101085
SPIKE DOWNLOAD https://maven.xpdustry.com/releases/com/xpdustry/nohorny-natives/0.1.0/nohorny-natives-0.1.0.jar
SPIKE MAPS before-native []
SPIKE native-model-load-ms=414.777
SPIKE MAPS after-model [.../native-tmp/nohorny-16378917604693156539-libnohorny.so]
SPIKE infer=1 ms=264.009 scores=[0.9977626, 0.0022373674]
SPIKE HTTP /127.0.0.1:18080 status=200 body=ok module=jdk.httpserver
SPIKE COMPLETE
```

**Read:** [the exact v0.1.0 loader](https://github.com/xpdustry/nohorny-natives/blob/1914e9adbce141ccb3681465e78a0783a5aa4e56/src/main/java/com/xpdustry/nohorny/natives/NoHornyNative.java#L56) extracts the platform resource with `Class.getResourceAsStream`, `Files.createTempFile`, and `deleteOnExit`. It calls `SymbolLookup.libraryLookup(file, Arena.global())`, then binds C functions using FFM downcall handles. It does **not** use JNI `System.load` or `System.loadLibrary`. A source snapshot is in [native-loader.java](evidence/native-loader.java).

**Design consequence:** this works across the proposed classloader boundary. Preserve `com/xpdustry/nohorny/natives/` resources when packaging the server. Provide a writable executable native extraction directory; the spike set `java.io.tmpdir` to an on-disk VM work directory. Every run used `--enable-native-access=ALL-UNNAMED`; running without it was not tested. The [Java 25 launcher documentation](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html) specifies `--illegal-native-access=warn` as the default, so this enable flag is recommended to suppress native-access warnings, rather than demonstrated to be necessary for startup on default Java 25. Owners running with a deny policy do need to enable native access. A manifest in a downloaded child jar does not configure the JVM launched with `java -jar mindustry.jar`; configure that JVM's launch command when possible. The native project's Java 25 requirement is independently verified in section 5. Windows, macOS, ARM64 and unusual mount policies were not run.

## 2. A second classloader and restarting the embedded server

**Ran: both restart forms succeeded, with no `UnsatisfiedLinkError`.** The harness stopped HTTP, the classifier and the Hikari pool, then started the same lifecycle object again on port 18080. It subsequently created a distinct second child loader while keeping the first loader alive, created a second native classifier class, and started the replacement server on the same port.

```text
SPIKE same-loader-restart scores=[0.9977626, 0.0022373674]
SPIKE second-loader distinct-native-class=true
SPIKE second-loader-restart scores=[0.9977626, 0.0022373674]
```

The mapping counts from [present.log](evidence/present.log) were:

| Phase | Distinct extracted NoHorny libraries mapped |
| --- | ---: |
| Before native initialization | 0 |
| Model loaded / 50 inferences / stopped | 1 |
| Restarted in the same loader | 1 |
| Restarted in a second loader | 2 |
| Both URL loaders closed | 2 |

**Read:** the [Java 25 SymbolLookup contract](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/SymbolLookup.html) distinguishes library lookups from JNI classloader ownership. The arena controls the library lifetime. A global arena never closes. Each independent copy of `NoHornyNative` extracts a new random file and opens another process-lifetime library. `NativeClassifier.close()` deletes its C++ classifier; it does not close that global arena.

The runtime result proves that closing the URL loaders did not unmap the libraries. Loader garbage collection was not verified; the stronger process-lifetime conclusion comes from the global-arena contract. The native loader also caches initialization failure in a static field: correcting a failed extraction environment does not make that same loader retry. Report the cause and require a JVM restart for recovery under the retained-loader design.

**Design consequence:** stop/start is supported **if the plugin retains and reuses the loader**. Close classifier instances, HTTP, pools and executors, drain in-flight work, and restore the thread context classloader (TCCL). Do not create a fresh native-owning loader on each toggle or promise in-process jar upgrades: old native libraries remain mapped until JVM exit. If server implementation replacement becomes necessary, a persistent native/API parent layer is another possible layout, but this spike did not implement it. `URLClassLoader.close()` closes jar resources, not these FFM libraries. High RSS after closing a classifier also includes native allocator retention; it is not proof that classifier objects leaked.

## 3. sql4md, soft dependencies and WAL

**Ran: yes.** With the GitHub release `sql4md-sqlite` v2.1.1 installed, both the plugin and child resolved `SQLiteDataSource` and `SQLiteConfig` from sql4md's loader. No sqlite-jdbc jar was included in the child URLs. The metadata declares `"softDependencies": ["sql4md-sqlite"]`.

```text
SPIKE CLASS child org.sqlite.SQLiteDataSource loader=mindustry.core.Platform$1@5251dc09 source=file:.../config/mods/sql4md-sqlite.jar
SPIKE CLASS child org.sqlite.SQLiteConfig loader=mindustry.core.Platform$1@5251dc09 source=file:.../config/mods/sql4md-sqlite.jar
SPIKE SQLITE version=3.53.4.0 journal=wal source=file:.../config/mods/sql4md-sqlite.jar
SPIKE FLYWAY migrations=1
SPIKE SQLITE rows=1
```

The child created `SQLiteConfig`, requested WAL, constructed `SQLiteDataSource`, used it through a one-connection Hikari pool, applied a real Flyway migration, inserted a row, and read it back. `PRAGMA journal_mode` returned `wal`.

**Ran without sql4md:** `bash run.sh absent` exited 1. Mindustry still loaded the optional-dependent spike plugin and hosted its map, but embedded startup failed:

```text
SPIKE CLASS parent org.sqlite.SQLiteConfig ABSENT
SPIKE CLASS child org.sqlite.SQLiteConfig ABSENT
java.lang.NoClassDefFoundError: org/sqlite/SQLiteConfig
Caused by: java.lang.ClassNotFoundException: org.sqlite.SQLiteConfig
SPIKE FAILED
```

See [absent.log](evidence/absent.log). The harness intentionally terminates on failures; production should report an actionable embedded-mode error and keep external-server mode available.

**Read and inspected:** [sql4md v2.1.1's build](https://github.com/xpdustry/sql4md/blob/58ad21207cf8af97a843198f2999abaf3dddc77e/build.gradle.kts#L25) pins `org.xerial:sqlite-jdbc:3.53.4.0`. The release jar's `META-INF/maven/org.xerial/sqlite-jdbc/pom.properties` and runtime JDBC metadata both confirm **3.53.4.0**, rather than NoHorny's current 3.54.1.0. The source snapshot is [sql4md-build.gradle.kts](evidence/sql4md-build.gradle.kts); jar hashes and metadata are in [environment.txt](evidence/environment.txt).

Mindustry v159 creates each plugin loader through [Platform.loadJar](https://github.com/Anuken/Mindustry/blob/v159/core/src/mindustry/core/Platform.java#L19), which is child-first for that plugin's own jar. Its parent is the shared [ModClassLoader](https://github.com/Anuken/Mindustry/blob/v159/core/src/mindustry/mod/ModClassLoader.java), which searches **all registered plugin loaders** after the application parent misses, with a recursion guard. [Mods.loadMod](https://github.com/Anuken/Mindustry/blob/v159/core/src/mindustry/mod/Mods.java#L1208) attaches each loader to that shared parent. Dependency declarations control loading order and required/optional status; they are not a per-dependency class visibility filter.

**Design consequence:** keep `org.sqlite.*` parent-owned, declare the soft dependency, check that it is installed/enabled before constructing embedded classes, and initialize after plugin dependencies. Compile against the supported sql4md-provided driver API rather than silently assuming the server's newer standalone driver. Use the explicit `SQLiteDataSource` path verified here. No JDBC `DriverManager` discovery behavior is claimed by this experiment.

## 4. Native memory, heap and timings

**Ran:** one classifier, the pinned `onnx-community/nsfw_image_detection-ONNX` revision `1ceb3c7fe1e9f3f2507e6df577437f23a9149fd5`, `onnx/model_fp16.onnx` (171,801,382 bytes / 163.84 MiB). Native jar: 18,163,989 bytes / 17.32 MiB. The VM had 4 vCPUs (AMD EPYC 9455), 8 GiB RAM, Linux x86_64, Temurin 25.0.5, and a running Mindustry sandbox map. Flags: `-Xms128m -Xmx512m -Djava.awt.headless=true --enable-native-access=ALL-UNNAMED`.

RSS comes from `/proc/self/status` (`kB` is KiB); live heap comes from `MemoryMXBean`. Each checkpoint requests GC and waits 200 ms; this makes live heap comparable, not an exhaustive allocation or leak profile. These are checkpoint values, not a sampled peak-RSS measurement. RSS includes the heap and every other resident JVM/native mapping; `RSS - heap-used` is **not** an exact measure of classifier-owned memory.

| Checkpoint | Process RSS (MiB) | Live heap (MiB) |
| --- | ---: | ---: |
| Before child loading, after runtime downloads | 249.56 | 23.65 |
| Dependencies initialized, before native loading | 296.16 | 31.14 |
| After FP16 model loading and HTTP health request | 887.38 | 31.92 |
| After 50 sequential inferences | 1,075.61 | 31.96 |
| After first stop | 1,038.73 | 31.97 |
| Restart in same loader, after one inference | 1,082.52 | 31.02 |
| Restart in second loader, after one inference | 1,103.88 | 34.66 |
| Both loaders closed | 1,060.59 | 34.15 |

![Measured process RSS compared with live Java heap](evidence/memory.png)

Committed heap stayed at **128 MiB** throughout. Relative to the dependencies-initialized baseline, RSS increased **591.21 MiB after loading** and **779.45 MiB after 50 inferences**, while live heap increased less than 1 MiB. The after-model checkpoint also includes HTTP/client initialization.

The other successful process runs agree on the size of the increase after 50 inferences: **781.64 MiB** with slf4md and **791.94 MiB** with selective child-first loading and the foreign plugin. Thus the observed additional RSS range was roughly **779–792 MiB**. The table above identifies one representative run to keep its phases directly comparable, not a precision guarantee. Same-loader model recreation took **83–166 ms** across these runs; first creation in each process took **403–434 ms**.

```text
SPIKE native-model-load-ms=414.777
SPIKE inference-ms first=264.009 mean=91.146 p50=86.369 p95=97.980 min=83.209 max=264.009
```

The timer surrounds `NativeClassifier.create`; it includes native extraction/binding and model creation on the first call. The model file and OS disk cache were already warm from earlier experiments; this is not a cold-machine or network download measurement. Inference times include JPEG decoding, pixel conversion, native inference and result copying; percentiles use the nearest-rank convention. All 50 input images were the same 64×64 orange JPEG, matching the orange image in the existing `ViTClassifierTest`. The requested test-resource JPEG does not exist at this commit: there is no server test-resources directory or JPEG in the repository. The script generates this substitute reproducibly. These timings establish viability on this VM, not production throughput or concurrency limits.

**Read:** the native release [pins OpenCV 5.0.0](https://github.com/xpdustry/nohorny-natives/blob/1914e9adbce141ccb3681465e78a0783a5aa4e56/CMakeLists.txt#L26). Its [ONNX tensor importer](https://github.com/opencv/opencv/blob/5.0.0/modules/dnn/src/onnx/onnx_graph_simplifier.cpp#L2052) explicitly converts FP16 tensors to FP32 and says it takes twice the FP16 RAM requirement. The smaller file does **not** imply half the loaded-model memory. NoHorny's `application.yaml` comment claiming halved memory should be corrected in the eventual migration.

**Design consequence:** start with one serialized classifier, expose RSS as well as heap metrics, and reserve roughly **1 GiB of additional process memory** for this classifier configuration. A **2 GiB container is a sensible initial minimum for a small embedded deployment**, then size for the actual Mindustry map, plugins, traffic and headroom. The sizing rationale is about 1.1 GiB observed RSS plus up to 384 MiB growth from the 128 MiB committed heap to its 512 MiB maximum, already around 1.5 GiB before other growth and unmeasured transient peaks. This is guidance, not a tested capacity guarantee. A 512 MiB or 1 GiB container is unsuitable for the observed run. The idle map had no players, so the successful `-Xmx512m` run does not establish a sufficient heap size for production. Additional classifier instances need their own models and workspaces; their memory/throughput scaling was not measured.

## 5. `jdk.httpserver` in common Java images

**Ran:** real containers on the Boat VM, overriding the image entrypoint:

```sh
bash check-modules.sh
# For each image:
docker pull "$image"
docker run --rm --entrypoint java "$image" --list-modules
```

| Image (linux/amd64 tags resolved on 2026-11-18) | Actual module line |
| --- | --- |
| `eclipse-temurin:21-jre` | `jdk.httpserver@21.0.13` |
| `eclipse-temurin:21-jdk` | `jdk.httpserver@21.0.13` |
| `eclipse-temurin:25-jre` | `jdk.httpserver@25.0.5` |
| `eclipse-temurin:25-jdk` | `jdk.httpserver@25.0.5` |
| `ghcr.io/pterodactyl/yolks:java_21` | `jdk.httpserver@21.0.13` |
| `ghcr.io/pterodactyl/yolks:java_25` | `jdk.httpserver@25.0.5` |

Full module lists are in [module-lists/](evidence/module-lists/); resolved registry digests and pull results are in [module-checks.log](evidence/module-checks.log). Pterodactyl's [Java 21 Dockerfile](https://github.com/pterodactyl/yolks/blob/master/java/21/Dockerfile) and [Java 25 Dockerfile](https://github.com/pterodactyl/yolks/blob/master/java/25/Dockerfile) also use Temurin JDK bases. These tags are mutable; the recorded digests identify what was actually run.

The running plugin successfully started, queried, stopped and rebound an HTTP server on `127.0.0.1:18080` in all three lifecycle attempts. No explicit `--add-modules` flag was needed in the tested Java 25 launch.

**Additional runtime check:** a tiny class-loading probe in `eclipse-temurin:21-jre` failed on the published native jar, as expected:

```text
java.lang.UnsupportedClassVersionError: com/xpdustry/nohorny/natives/NativeClassifier ... class file version 69.0 ... only recognizes ... up to 65.0
```

See [java21.log](evidence/java21.log). **Design consequence:** `jdk.httpserver` is available in all six requested images, including JREs. Java **25+** is still mandatory for this native artifact and the current NoHorny build. Feature-detect the module for custom `jlink` runtimes or owners using `--limit-modules`; those were not tested. A `jlink` distribution must also preserve `java.desktop` for `BufferedImage`/ImageIO. Java 21's HTTP module alone is insufficient to run this server.

## 6. Dependency conflicts and parent-first loading

**Ran:** a jar inventory and class-origin probes found none of the following packages in the v159 server or sql4md-sqlite release. Each dependency loaded from the child and passed a relevant operation:

| Dependency | Version tested | Child operation |
| --- | --- | --- |
| Jackson 3 (`tools.jackson`) | 3.1.7 | Serialize JSON and parse it back |
| Jackson annotations (`com.fasterxml.jackson.annotation`) | 2.21 | Loaded alongside Jackson 3 |
| Flyway | 12.4.0 | Discover SQLite support and apply a real migration |
| BouncyCastle | 1.86 | Argon2id derivation using the lightweight API |
| Bucket4j | 8.22.0 | Consume a one-token bucket: `true/false` |
| Caffeine | 3.2.4 | Create a bounded cache, put and get |
| HikariCP | 7.0.2 | Start, borrow SQLite connections and close the pool |

Versions follow the repository catalog and Spring Boot 4.1.2 BOM; see [artifacts.txt](evidence/artifacts.txt) for every resolved runtime URL. Spring Boot itself is not on the child classpath. [jar-inventory.txt](evidence/jar-inventory.txt) records the package checks. Jackson 3's core/databind namespace avoids Jackson 2 core/databind conflicts, but its annotation package is still shared and needs the same isolation consideration as the other libraries.

**Ran with slf4md:** `bash run.sh slf4md` also completed all operations, 50 inferences and both restarts. Parent and child both resolved `org.slf4j.LoggerFactory` from slf4md v1.3.0's **SLF4J 2.0.18**, instead of the child's bundled 2.0.20. Hikari logging worked through the existing bridge. See [slf4md.log](evidence/slf4md.log) and [slf4j-version.txt](evidence/slf4j-version.txt).

This mode used parent-first loading. Selective child-first loading with slf4md installed was not run as a combined case; the expectation that SLF4J still delegates to its parent follows from the loader's prefix policy, not a combined runtime result.

**Ran an adversarial plugin combination:** the harness installed an unrelated `foreign-plugin` carrying unrelocated Bucket4j **7.6.0**. There is no declared dependency from the spike to that plugin. With ordinary parent-first child loading, both origin probes selected the foreign jar and startup failed:

```text
SPIKE CLASS child io.github.bucket4j.Bucket loader=mindustry.core.Platform$1@16439357 source=file:.../foreign-plugin.jar
java.lang.NoSuchMethodError: 'io.github.bucket4j.local.LocalBucketBuilder io.github.bucket4j.local.LocalBucketBuilder.addLimit(java.util.function.Function)'
SPIKE FAILED
```

Commands and results:

```sh
JAVA_HOME=~/work/nohorny-spike/jdk bash run.sh collision  # exit 1
JAVA_HOME=~/work/nohorny-spike/jdk bash run.sh isolated   # exit 0
```

In the identical combination with selective child-first loading enabled, the probe selected the child’s 8.22.0 jar and all operations, inference and restart tests succeeded. SQLite still resolved from sql4md. See [collision.log](evidence/collision.log) and [isolated.log](evidence/isolated.log).

**Design consequence:** parent-first is sufficient for the bare tested server, but it does not isolate private dependencies from arbitrary installed plugins. Use selective child-first loading for `tools.jackson`, Jackson annotations, Flyway, BouncyCastle, Bucket4j, Caffeine, HikariCP, the server implementation and its native binding package. Always delegate JDK classes, Mindustry/Arc, `nohorny-common` and `org.sqlite` to the parent. Keep SLF4J parent-first deliberately to use slf4md; provide a compatible fallback when absent. No dependency library type should cross the lifecycle interface.

Set the TCCL while initializing server services and when creating their worker threads; restore it on return and close workers on stop. The successful Flyway run used the child TCCL. For a shaded distribution, preserve native resource paths and merge `META-INF/services` (including Flyway providers), and handle signed dependency metadata appropriately. The spike loads dependency jars separately and does **not** certify a particular Shadow configuration or frontend jar packaging. BouncyCastle was exercised through its lightweight Argon2 API; global JCE provider registration was not tested and would introduce process-wide state even with class isolation.

The experimental override only changes class lookup. `getResource`/`getResources` remain parent-first, so production must also isolate owned resource paths and service descriptors, or guarantee the plugin/application jars cannot contain competing copies. The shared `ModClassLoader` does not expose sibling plugin resources, but the application and NoHorny plugin jars can still shadow child resources. The foreign-plugin fixture copied only classes, so this experiment did not test resource collisions.

## Reproduction and handoff

- Read repository `AGENTS.md` and `~/.claude/CLAUDE.md` before starting. Used the existing verified reference checkout `~/.phinner/sources/xpdustry-nohorny-natives`; its Java sources match the v0.1.0 release tag. sql4md source and the GitHub release artifact were both checked.
- VM: `boat new --no-env --no-snapshots --ttl 10800 --type default --name nohorny-embedded-spike --json` created `bx_stzwpdqn`. All large files, model/native extraction, build outputs and runs lived in `~/work/nohorny-spike` on its disk. Mindustry was never run on the local machine.
- A Temurin Java 25 JDK was downloaded from `https://api.adoptium.net/v3/binary/latest/25/ga/linux/x64/jdk/hotspot/normal/eclipse`, then extracted under `~/work/nohorny-spike/jdk`. `boat scp -r spike/embedded-classloader bx_stzwpdqn:/home/user/work/nohorny-spike/source` copied the harness; `boat exec --timeout 600` ran builds and experiments. The scripts expect JDK 25, Maven, Python 3, curl, unzip and, for module checks, Docker and ripgrep.
- Run `build.sh`, then the desired `run.sh` modes and `check-modules.sh`. Modes `absent` and `collision` intentionally fail. Plugin installations live separately in `build/run-<mode>/config/mods`; model, downloaded libraries and database live in shared `build/runtime`. Remove a mode's run directory if changing its installed plugins; remove the disposable shared `build/runtime/spike.db*` for a fresh schema. A repeated run normally reports zero new migrations. Removing `build/runtime/cache` forces runtime dependency downloads; removing the model file forces its download too.
- Retained logs came from this order after the final code build: present (superseded), slf4md, absent, collision, isolated, then removal of `build/runtime/cache` and `build/runtime/spike.db*`, then the final present run. The shared database explains row counts above one in the earlier modes. The final present log starts with a fresh schema and records all dependency downloads. Container module checks finished before these retained benchmark runs.
- [record-evidence.sh](record-evidence.sh) consolidates the actual Java 21 probe source and capture commands for the environment, package inventory and SLF4J metadata. It was added after VM deletion and was syntax-checked, not rerun against that VM. Its additional optional-plugin hashing step improves future captures; hashes for slf4md and the Bucket4j 7.6.0 fixture were not retained in the original experiment.
- Initial console EOF caused a busy prompt loop. The checked-in script keeps stdin open with a FIFO; all reported benchmark numbers come from the corrected script, with module container work finished. Benchmark numbers are from the final fresh dependency-download run; the model remained cached. No permanent application tests were added.
- The harness calls `System.exit` after recording the experiment; run it only on a disposable VM. It deliberately does not implement production download integrity checks, failure recovery, concurrent request handling or automatic missing-dependency UI.
- Evidence was copied back before `boat delete bx_stzwpdqn --yes --json`. Deletion completed at `2026-11-18T02:29:48.651Z`; [vm-deletion.json](evidence/vm-deletion.json) records the completed operation. No push or PR was made. The requested branch name was already attached to another worktree; this assigned worktree was created on `spike/embedded-classloader-1`, so its commit stays there for the parent to cherry-pick without moving the other worktree's branch.
- Independent review by Opus 5.5 found no material issues and confirmed all six conclusions against retained logs and source. Its scope, resource-loading, operator-guidance and reproducibility clarifications are incorporated here; no additional runtime experiments were performed after VM deletion. The initial spike commit is `156610c`.
