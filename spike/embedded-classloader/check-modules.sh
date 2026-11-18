#!/usr/bin/env bash
set -euo pipefail
mkdir -p build/module-lists
for image in eclipse-temurin:21-jre eclipse-temurin:21-jdk eclipse-temurin:25-jre eclipse-temurin:25-jdk ghcr.io/pterodactyl/yolks:java_21 ghcr.io/pterodactyl/yolks:java_25; do
    label="${image//\//_}"
    label="${label//:/_}"
    echo "IMAGE $image"
    docker pull "$image"
    docker image inspect "$image" --format '{{join .RepoDigests "\n"}}'
    docker run --rm --entrypoint java "$image" --list-modules > "build/module-lists/$label.txt"
    rg '^jdk.httpserver@' "build/module-lists/$label.txt"
done
