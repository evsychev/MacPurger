#!/bin/bash
set -euo pipefail

cd "$(dirname "$0")/.."
if [[ $(uname -s) != Darwin ]]; then
    echo "Build the macOS app on a Mac." >&2
    exit 1
fi

if [[ -n ${MAVEN_REPO_LOCAL:-} ]]; then
    set -- "-Dmaven.repo.local=$MAVEN_REPO_LOCAL" "$@"
fi
"${MVN:-mvn}" "$@" package dependency:build-classpath \
    -DincludeScope=runtime -Dmdep.outputFile=target/runtime.path -Dmdep.regenerateFile=true
module_path="target/MacPurger.jar:$(< target/runtime.path)"

mkdir -p target/dist
staging=$(mktemp -d "target/dist/build.XXXXXX")
jpackage --type app-image --name MacPurger --app-version 1.0 \
    --dest "$staging" --module-path "$module_path" \
    --module com.macpurger/org.company.Main --add-modules jdk.localedata,ch.qos.logback.classic \
    --java-options '--enable-native-access=javafx.graphics' \
    --mac-package-identifier com.macpurger.cleaner

app=target/dist/MacPurger.app
if [[ -e "$app" ]]; then mv "$app" "$staging/previous.app"; fi
if mv "$staging/MacPurger.app" "$app"; then
    rm -rf "$staging"
    echo "$app"
else
    if [[ -d "$staging/previous.app" ]]; then mv "$staging/previous.app" "$app"; fi
    exit 1
fi
