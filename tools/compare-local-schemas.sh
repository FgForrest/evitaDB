#!/usr/bin/env bash
# Own the local server from startup through comparison, including failure cleanup.
set -euo pipefail

usage() {
	echo 'Usage: bash tools/compare-local-schemas.sh <graphql|openapi> [--original URL] [--output FILE]'
}

case "${1:-}" in
	graphql) api=graphQL; endpoint=gql; mime=application/graphql ;;
	openapi) api=rest; endpoint=rest; mime=application/json ;;
	-h|--help) usage; exit 0 ;;
	*) usage >&2; exit 2 ;;
esac
kind=$1
url="https://localhost:5555/$endpoint/evita"
shift
options=(--new "$url")
while (( $# )); do
	case "$1" in
		--original|--output)
			if (( $# < 2 )) || [[ -z "$2" || "$2" == --* ]]; then usage >&2; exit 2; fi
			options+=("$1" "$2")
			shift 2
			;;
		-h|--help) usage; exit 0 ;;
		*) usage >&2; exit 2 ;;
	esac
done

for program in curl docker; do
	if ! command -v "$program" >/dev/null 2>&1; then
		echo "Schema comparison requires $program on PATH." >&2
		exit 1
	fi
done
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if [[ ! -f "$root/evita_server/target/evita-server.jar" ]]; then
	echo 'Build evita_server/target/evita-server.jar from this checkout first.' >&2
	exit 1
fi
run_dir="$(mktemp -d "${TMPDIR:-/tmp}/evita-schema-diff.XXXXXXXX")"
log="$run_dir/server.log"

server_pid=
comparison_pid=
finish() {
	local status=$? deadline=$((SECONDS + 10)) pid
	for pid in "$comparison_pid" "$server_pid"; do
		[[ -n "$pid" ]] || continue
		kill -TERM "$pid" 2>/dev/null || true
	done
	for pid in "$comparison_pid" "$server_pid"; do
		[[ -n "$pid" ]] || continue
		while kill -0 "$pid" 2>/dev/null && (( SECONDS < deadline )); do sleep 1; done
		if kill -0 "$pid" 2>/dev/null; then
			echo "Schema comparison child PID $pid did not stop. See $log." >&2
			if (( status == 0 )); then status=1; fi
		else
			wait "$pid" 2>/dev/null || true
		fi
	done
	exit "$status"
}
trap finish EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM

(cd "$root/evita_server" && exec bash ./run-server.sh) > "$log" 2>&1 &
server_pid=$!
echo "Schema server log: $log"
SECONDS=0
while (( SECONDS < 120 )) && kill -0 "$server_pid" 2>/dev/null; do
	# The log belongs to this process. A successful response from an earlier server is insufficient.
	if grep -q "API \`$api\` listening" "$log" &&
		curl --silent --fail --insecure --max-time 2 --header "Accept: $mime" --output /dev/null "$url"; then
		bash "$root/tools/diff-$kind-schemas.sh" "${options[@]}" &
		comparison_pid=$!
		comparison_status=0
		wait "$comparison_pid" || comparison_status=$?
		comparison_pid=
		exit "$comparison_status"
	fi
	sleep 2
done

echo "Schema server did not become ready at $url. See $log." >&2
tail -40 "$log" >&2
exit 1
