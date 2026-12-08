#!/bin/bash
set -euo pipefail

cd "$(dirname "$0")/.."
case "$(uname -sm)" in
    "Darwin arm64") classifier=mac-aarch64 ;;
    "Darwin x86_64") classifier=mac ;;
    *) echo "Build the macOS app on an Intel or Apple Silicon Mac." >&2; exit 1 ;;
esac

maven=${MVN:-mvn}
repository=${MAVEN_REPO_LOCAL:-"$HOME/.m2/repository"}
"$maven" "-Dmaven.repo.local=$repository" "$@" package

fx_version=$(xmllint --xpath "string(//*[local-name()='javafx.version'])" pom.xml)
module_path=target/MacPurger.jar
for module in base graphics controls fxml; do
    artifact="javafx-$module"
    jar="$repository/org/openjfx/$artifact/$fx_version/$artifact-$fx_version-$classifier.jar"
    if [[ ! -f "$jar" ]]; then echo "Missing JavaFX module: $jar" >&2; exit 1; fi
    module_path="$module_path:$jar"
done

mkdir -p target/dist
staging=$(mktemp -d "target/dist/build.XXXXXX")
jpackage --type app-image --name MacPurger --app-version 1.0 \
    --dest "$staging" --module-path "$module_path" \
    --module com.macpurger/org.company.Main --add-modules jdk.localedata \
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
