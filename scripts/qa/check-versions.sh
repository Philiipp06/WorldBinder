#!/usr/bin/env bash
# Checks WorldBinder against other Minecraft and NeoForge releases without starting the game.
#   scripts/qa/check-versions.sh fabric 26.1 26.2 26.3 26.4 26.4.1     links the Fabric jar (see LinkCheck.java)
#   scripts/qa/check-versions.sh neoforge 26.3.0.95 26.4.0.5-beta      links the NeoForge jar
#   scripts/qa/check-versions.sh data 26.1 26.2 26.3                   runs the regression suite on older game classes
# Build the jars before linking. Mojang's files are downloaded once to build/check-versions and verified by SHA-1.
# The NeoForge check compiles against each release, which also makes Gradle fetch and patch its Minecraft.
set -euo pipefail
shopt -s inherit_errexit
cd "$(dirname "$0")/../.."
loader=${1:?fabric, neoforge or data}; shift
cache=build/check-versions
mkdir -p "$cache"
version=$(sed -n 's/^mod_version=//p' gradle.properties)
java=${JAVA_HOME:+$JAVA_HOME/bin/}java
failed=0
case $(uname -s) in MINGW*|MSYS*|CYGWIN*) separator=';' ;; *) separator=: ;; esac # Java's class path on Windows

json() {
    node -p "const data = JSON.parse(require('fs').readFileSync('$1', 'utf8')); $2"
}

download() { # url sha1 target
    if [ ! -s "$3" ]; then
        curl -fsSL --retry 3 -o "$3.part" "$1"
        echo "$2  $3.part" | sha1sum -c --quiet
        mv "$3.part" "$3"
    fi
}

metadata() {
    local manifest=$cache/manifest.json meta=$cache/$1.json
    if [ ! -s "$meta" ]; then
        curl -fsSL --retry 3 -o "$manifest" https://piston-meta.mojang.com/mc/game/version_manifest_v2.json
        curl -fsSL --retry 3 -o "$meta" "$(json "$manifest" "data.versions.find(item => item.id === '$1').url")"
    fi
}

client_jar() {
    metadata "$1"
    local url sha
    read -r url sha < <(json "$cache/$1.json" "data.downloads.client.url + ' ' + data.downloads.client.sha1")
    download "$url" "$sha" "$cache/minecraft-$1.jar"
    echo "$cache/minecraft-$1.jar"
}

# Mojang's own libraries change together with the game; the others stay compatible.
mojang_libraries() {
    metadata "$1"
    local url sha
    while read -r url sha; do
        download "$url" "$sha" "$cache/$(basename "$url")"
        printf '%s%s' "$separator" "$cache/$(basename "$url")"
    done < <(json "$cache/$1.json" "data.libraries.filter(item => /^com.mojang:(authlib|brigadier|datafixerupper):[^:]+\$/.test(item.name)).map(item => item.downloads.artifact.url + ' ' + item.downloads.artifact.sha1).join('\n')")
}

for release in "$@"; do
    echo "== $loader $release"
    if [ "$loader" = fabric ]; then
        target=$(client_jar "$release")
        "$java" scripts/qa/LinkCheck.java "build/libs/worldbinder-$version+mc26.1-26.4.1-fabric.jar" "$target" || failed=1
    elif [ "$loader" = data ]; then
        target=$(client_jar "$release")
        libraries=$(mojang_libraries "$release")
        sh gradlew regressionTest "-PregressionMinecraft=$target$libraries" --console=plain --quiet > "$cache/data-$release.log" 2>&1 || failed=1
        grep -E "WORLDBINDER_REGRESSION_PASS" "$cache/data-$release.log" || { tail -40 "$cache/data-$release.log"; failed=1; }
    else
        sh gradlew :neoforge:compileJava "-PneoforgeVersion=$release" --console=plain --quiet
        modules=${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1
        mapfile -t libraries < <(find "$modules/net.neoforged" "$modules/net.neoforged.fancymodloader" \
            \( -name "neoforge-$release-universal.jar" -o -name "bus-[0-9]*.jar" -o -name "loader-[0-9]*.jar" \) ! -name "*sources*")
        "$java" scripts/qa/LinkCheck.java "neoforge/build/libs/worldbinder-$version+mc26.3-26.4.1-neoforge.jar" \
            "neoforge/build/moddev/artifacts/minecraft-patched-$release.jar" "${libraries[@]}" || failed=1
    fi
done
exit $failed
