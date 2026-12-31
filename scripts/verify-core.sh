#!/usr/bin/env sh
set -eu
cd "$(dirname "$0")/.."
classes=$(mktemp -d)
trap 'rm -rf "$classes"' EXIT
javac -d "$classes" src/main/java/com/contractbuilder/core/*.java scripts/CoreSmokeTest.java scripts/AdvancedSmokeTest.java scripts/GitHubSmokeTest.java scripts/Milestone5SmokeTest.java scripts/AiTransportSmokeTest.java scripts/RuntimeMappingSmokeTest.java
java -cp "$classes" CoreSmokeTest
java -cp "$classes" AdvancedSmokeTest
java -cp "$classes" GitHubSmokeTest
java -cp "$classes" Milestone5SmokeTest
java -cp "$classes" AiTransportSmokeTest
java -cp "$classes" RuntimeMappingSmokeTest
