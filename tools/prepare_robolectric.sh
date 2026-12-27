#!/usr/bin/env bash
# Resolve Robolectric 4.16.1 runtimes before Gradle starts isolated test processes.
set -euo pipefail
manifest="$(dirname "$0")/robolectric.sha512"
dest="${1:?Expected a directory for the verified jars}"
mkdir -p "$dest"

fetch_runtime() {
    local sha="$1" file="$2" version url repo
    version="${file#android-all-instrumented-}"
    version="${version%.jar}"
    cd "$dest" || return 1
    if [[ -f "$file" ]] && echo "$sha  $file" | sha512sum -c --status; then
        return 0
    fi
    for repo in https://repo.maven.apache.org/maven2 https://maven-central.storage-download.googleapis.com/maven2; do
        url="$repo/org/robolectric/android-all-instrumented/$version/$file"
        if curl -fsSL --proto '=https' --retry 1 --retry-max-time 40 --connect-timeout 10 --max-time 180 "$url" -o "$file.part" &&
            echo "$sha  $file.part" | sha512sum -c --status; then
            mv "$file.part" "$file"
            return 0
        fi
    done
    echo "Could not download and verify $file" >&2
    return 1
}

export dest
export -f fetch_runtime
xargs -P 2 -n 2 bash -c 'fetch_runtime "$1" "$2"' _ < "$manifest"
