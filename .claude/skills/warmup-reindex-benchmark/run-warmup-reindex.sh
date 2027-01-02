#!/usr/bin/env bash
#
# One full WARM_UP reindex + goLive, end to end: starts the target server, waits for it to be ready,
# runs the load, tears the server down and summarises. This is the entry point for "how long does
# publishing this catalog take" - the other two scripts exist for when you want the halves separately
# (profiling the writer, or driving several loads against one server).
#
# Completion and readiness are detected by log CONTENT, never by process liveness: a finished JVM
# lingers as a zombie and `ps` still sees it, so a liveness check hangs forever on a job that is
# already done.
#
#   ROOT           evitaDB checkout to measure                (default: this checkout)
#   READER_ROOT    checkout the loader jar comes from         (default ROOT) - set it when the measured
#                  build cannot open the snapshot (an older storage protocol): the reader then comes from
#                  a build that can, and only the writer - the side being measured - comes from ROOT
#   RUN            run label, names the log directories       (default <git-short-sha>)
#   CATALOG        source catalog name                        (default catalog)
#   PRISTINE_DIR   parent of the <CATALOG>/ snapshot folder   (default /var/tmp/evita-warmup-bench/pristine)
#   BENCH_DIR      root for run artifacts (default: a fresh directory under /var/tmp/evita-warmup-bench)
#   SERVER_XMX     writer heap                                (default 23g)
#   READER_XMX     reader heap                                (default 14g)
#   READER_XMS     reader initial heap                        (default 8g)
#   MAX_PER_COLL   cap entities per collection, 0 = unlimited (default 0)
#   COLLECTIONS    comma-separated subset of collections      (default all)
#   READY_TIMEOUT  seconds to wait for the server             (default 180)
#   GRPC_PORT      local gRPC port for the writer and reader (default 5555)
#   PROFILE        none | jfr | alloc | cpu                   (default none)
#   AP_LIB         libasyncProfiler.so, required for alloc/cpu
#   PROFILE_DUMP_TIMEOUT  seconds to let the profiler flush   (default 120)
#
# Anything else the two underlying scripts accept can be exported and will be inherited.

set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="${ROOT:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)}"
READER_ROOT="${READER_ROOT:-${ROOT}}"
CATALOG="${CATALOG:-catalog}"
PRISTINE_DIR="${PRISTINE_DIR:-/var/tmp/evita-warmup-bench/pristine}"
# Keep the measured catalog on the same storage as earlier runs even when /tmp is tmpfs.
if [[ -z "${BENCH_DIR:-}" ]]; then
	bench_root=/var/tmp/evita-warmup-bench
	mkdir -p "${bench_root}" || exit 1
	BENCH_DIR="$(mktemp -d "${bench_root}/run.XXXXXXXX")" || exit 1
fi
SERVER_XMX="${SERVER_XMX:-23g}"
READER_XMX="${READER_XMX:-14g}"
READER_XMS="${READER_XMS:-8g}"
MAX_PER_COLL="${MAX_PER_COLL:-0}"
COLLECTIONS="${COLLECTIONS:-}"
READY_TIMEOUT="${READY_TIMEOUT:-180}"
GRPC_PORT="${GRPC_PORT:-${TARGET_PORT:-5555}}"
PROFILE="${PROFILE:-none}"
AP_LIB="${AP_LIB:-}"
PROFILE_DUMP_TIMEOUT="${PROFILE_DUMP_TIMEOUT:-120}"

if [[ "${PROFILE}" == "alloc" || "${PROFILE}" == "cpu" ]] && [[ -z "${AP_LIB}" || ! -f "${AP_LIB}" ]]; then
	echo "ERROR: PROFILE=${PROFILE} needs AP_LIB pointing at libasyncProfiler.so." >&2
	exit 1
fi
RUN="${RUN:-$(git -C "${ROOT}" rev-parse --short HEAD 2>/dev/null || echo run)}"
if [[ ! "${RUN}" =~ ^[[:alnum:]_.-]+$ || "${RUN}" == . || "${RUN}" == .. ]]; then
	echo 'ERROR: RUN must be a single run label using letters, numbers, dots, underscores or dashes.' >&2
	exit 1
fi

SRV_LOG_DIR="${BENCH_DIR}/server/${RUN}"
RUN_LOG_DIR="${BENCH_DIR}/runs/${RUN}"
SRV_OUT="${SRV_LOG_DIR}/stdout.log"
TARGET_DATA_DIR="${TARGET_DATA_DIR:-${SRV_LOG_DIR}/data}"

if [[ -e "${SRV_LOG_DIR}" || -e "${RUN_LOG_DIR}" ]]; then
	echo "ERROR: RUN=${RUN} already has logs in ${BENCH_DIR}. Choose a new run label." >&2
	exit 1
fi
if [[ -d "${TARGET_DATA_DIR}" && -n "$(ls -A "${TARGET_DATA_DIR}")" ]]; then
	echo "ERROR: choose an empty TARGET_DATA_DIR for a full reindex." >&2
	exit 1
fi
mkdir -p "${SRV_LOG_DIR}" "${RUN_LOG_DIR}" || exit 1

stamp() { echo "[$(date +%H:%M:%S)] $*"; }

stamp "checkout : ${ROOT}"
GIT_SHA="$(git -C "${ROOT}" rev-parse --short HEAD 2>/dev/null || echo unknown)"
GIT_BRANCH="$(git -C "${ROOT}" branch --show-current 2>/dev/null || echo detached)"
stamp "git      : ${GIT_SHA} (${GIT_BRANCH})"
[[ "${READER_ROOT}" != "${ROOT}" ]] && stamp "reader   : ${READER_ROOT}"
stamp "catalog  : ${CATALOG} from ${PRISTINE_DIR}"
stamp "heaps    : writer ${SERVER_XMX}, reader ${READER_XMX}/${READER_XMS}"

# ---------------------------------------------------------------- writer -----
stamp "starting target server${PROFILE:+ (PROFILE=${PROFILE})}"
XMX="${SERVER_XMX}" XMS="${SERVER_XMX}" RESET_DATA=false \
	ROOT="${ROOT}" TARGET_DATA_DIR="${TARGET_DATA_DIR}" LOG_DIR="${SRV_LOG_DIR}" \
	GRPC_PORT="${GRPC_PORT}" PROFILE="${PROFILE}" AP_LIB="${AP_LIB}" \
	"${SCRIPT_DIR}/run-warmup-target-server.sh" > "${SRV_OUT}" 2>&1 &
SERVER_PID=$!

COLLAPSED="${SRV_LOG_DIR}/writer-${PROFILE:-none}.collapsed"

# The launcher execs the JVM. Give it time to flush the profiler before escalating on that same PID.
# Once the JVM has exited, wait reaps it and its dump is complete.
teardown() {
	local waited=0 timeout=5
	if [[ "${PROFILE}" == "alloc" || "${PROFILE}" == "cpu" ]]; then
		timeout="${PROFILE_DUMP_TIMEOUT}"
	fi
	if kill -TERM "${SERVER_PID}" 2>/dev/null; then
		while kill -0 "${SERVER_PID}" 2>/dev/null && (( waited < timeout )); do
			sleep 1
			waited=$(( waited + 1 ))
		done
		if kill -0 "${SERVER_PID}" 2>/dev/null; then
			stamp "WARNING: target JVM did not exit after ${timeout}s"
			kill -KILL "${SERVER_PID}" 2>/dev/null || true
		fi
	fi
	wait "${SERVER_PID}" 2>/dev/null || true
}
trap teardown EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

READY=false
for (( elapsed = 0; elapsed < READY_TIMEOUT; elapsed++ )); do
	if ! kill -0 "${SERVER_PID}" 2>/dev/null; then break; fi
	if grep -q 'API .gRPC. listening' "${SRV_OUT}" 2>/dev/null; then READY=true; break; fi
	if grep -qE 'BindException|FolderAlreadyUsed|Exception in thread "main"' "${SRV_OUT}" 2>/dev/null; then break; fi
	sleep 1
done

if [[ "${READY}" != "true" ]]; then
	stamp "SERVER DID NOT BECOME READY within ${READY_TIMEOUT}s - aborting"
	tail -40 "${SRV_OUT}"
	echo "RUN_STATUS=SERVER_NOT_READY"
	exit 1
fi
stamp "target server ready"

# ---------------------------------------------------------------- loader -----
stamp "running reindex (${COLLECTIONS:-all collections}) - a full production catalog takes tens of minutes"
ROOT="${READER_ROOT}" CATALOG="${CATALOG}" PRISTINE_DIR="${PRISTINE_DIR}" \
	XMX="${READER_XMX}" XMS="${READER_XMS}" MAX_PER_COLL="${MAX_PER_COLL}" \
	COLLECTIONS="${COLLECTIONS}" TARGET_MODE=remote TARGET_HOST=localhost TARGET_PORT="${GRPC_PORT}" \
	WORK_DIR="${RUN_LOG_DIR}/work" PER_ENTITY_CSV="${RUN_LOG_DIR}/per-entity.csv" \
	LOG_DIR="${RUN_LOG_DIR}" \
	"${SCRIPT_DIR}/run-warmup-load.sh" > "${RUN_LOG_DIR}/stdout.log" 2>&1
LOAD_EXIT=$?
stamp "load exit=${LOAD_EXIT}"

# ------------------------------------------------------------- teardown ------
stamp "on-disk target catalog: $(du -sh "${TARGET_DATA_DIR}" 2>/dev/null | cut -f1)"
teardown
trap - EXIT
YOUNG_GCS="$(grep -c 'Pause Young' "${SRV_LOG_DIR}/gc.log" 2>/dev/null)"
FULL_GCS="$(grep -c 'Pause Full' "${SRV_LOG_DIR}/gc.log" 2>/dev/null)"
stamp "writer GC: ${YOUNG_GCS:-0} young, ${FULL_GCS:-0} full"

echo
# The report is fenced by `===` rules on BOTH sides of its title, so a naive range ending at the first
# rule prints the title and nothing else - stop at the second one instead.
sed 's/\x1b\[[0-9;]*m//g' "${RUN_LOG_DIR}/stdout.log" |
	awk '/SINGLE-THREADED WARM_UP BULK LOAD - RESULT/ { f = 1 } f { print; if (/^=+$/ && ++n == 2) exit }'
echo
echo "LOAD_EXIT=${LOAD_EXIT}"
echo "RUN_STATUS=MEASUREMENT-DONE-${RUN}"
echo "artifacts: ${RUN_LOG_DIR} (loader), ${SRV_LOG_DIR} (server + GC log)"
if [[ "${PROFILE}" == "alloc" || "${PROFILE}" == "cpu" ]]; then
	if [[ -s "${COLLAPSED}" ]]; then
		echo "profile  : ${COLLAPSED} ($(wc -c < "${COLLAPSED}") bytes)"
	else
		stamp "WARNING: ${COLLAPSED} is missing or empty. The profile did not complete."
	fi
	echo "           copy it out of the tree before the next 'mvn clean'"
fi

# The loader's status is carried out of here, but only at the very end: the server still has to be torn
# down, the report still has to be printed and RUN_STATUS still has to be emitted, all of which happen
# above regardless of how the load went. Falling off the end instead would return 0 for a load that
# failed its post-copy count verification - and a caller gating on the exit code would read a short,
# meaninglessly fast load as a good measurement. The loader distinguishes 0 (counts verified), 2 (load
# stands but counts unverified) and 1 (run failed); all three are passed through unchanged.
exit "${LOAD_EXIT}"
