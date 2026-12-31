#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 1 || -z "$1" || "$1" == "-" ]]; then
	echo "Usage: $0 NEW_DIRECTORY" >&2
	exit 2
fi
if [[ -e "$1" || -L "$1" ]]; then
	echo "Refusing to overwrite $1" >&2
	exit 1
fi
source_dir=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd -P)
if [[ -n ${JAVA_HOME:-} ]]; then
	export PATH="$JAVA_HOME/bin:$PATH"
fi
classpath=$(mktemp)
trap 'rm -- "$classpath"' EXIT
mvn -B -q -f "$source_dir/pom.xml" org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath \
	-Dmdep.outputFile="$classpath"
dependencies=$(cat "$classpath")
(
	mkdir -- "$1"
	CDPATH= cd -- "$1"
	java -Dorg.slf4j.simpleLogger.defaultLogLevel=warn -cp "$dependencies" \
		"$source_dir/ShowcaseCatalog.java" "$source_dir/watches.tsv"
)
