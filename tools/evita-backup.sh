#!/usr/bin/env bash
#
#                         _ _        ____  ____
#               _____   _(_) |_ __ _|  _ \| __ )
#              / _ \ \ / / | __/ _` | | | |  _ \
#             |  __/\ V /| | || (_| | |_| | |_) |
#              \___| \_/ |_|\__\__,_|____/|____/
#
#   Copyright (c) 2026
#
#   Licensed under the Business Source License, Version 1.1 (the "License");
#   you may not use this file except in compliance with the License.
#   You may obtain a copy of the License at
#
#   https://github.com/FgForrest/evitaDB/blob/master/LICENSE
#
#   Unless required by applicable law or agreed to in writing, software
#   distributed under the License is distributed on an "AS IS" BASIS,
#   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
#   See the License for the specific language governing permissions and
#   limitations under the License.
#
# Backs up all catalogs of a running evitaDB server into a local folder, or restores them from it, through the REST or
# the GraphQL system API. Only polls - needs nothing but bash, curl, jq, dd and sha256sum (or shasum).
#
# Usage:
#   evita-backup.sh backup|restore --api rest|graphql --url <server> --dir <folder>
#     [--catalog <name>]... [--full] [--include-wal]
#     [--snapshot <timestamp>] [--on-conflict fail|skip|replace]
#     [--cacert <file> | --insecure] [--cert <file> --key <file>]
#     [--poll-interval <seconds>] [--timeout <seconds>] [--chunk-size <bytes>]
#
# backup  writes every run into a new sub-folder <folder>/<timestamp>/ with one <catalog>.zip per catalog and
#         a manifest.json (sizes, SHA-256, outcome per catalog). Inactive, unusable and read-only catalogs are skipped.
# restore restores the zips of <folder> (or of <folder>/<timestamp> chosen by --snapshot) - only those the manifest
#         marks as `ok`, verified against their size and SHA-256 - and activates the restored catalogs. An existing
#         catalog is left untouched with --on-conflict fail (default), only activated with skip, and replaced by the
#         restored one with replace.
#
# --chunk-size sets the size of the uploaded chunks (1 MB by default); it must fit `api.maxEntitySizeInBytes`.
#
# Exit code is non-zero when any catalog failed.

set -uo pipefail

readonly CHUNK_ATTEMPTS=5
readonly BACKUP_ATTEMPTS=3

COMMAND=""
API=""
URL=""
DIR=""
CATALOGS=()
FULL=false
INCLUDE_WAL=false
SNAPSHOT=""
ON_CONFLICT="fail"
POLL_INTERVAL=2
CHUNK_SIZE=1048576
TIMEOUT=3600
CURL_OPTS=(--silent --show-error)
FAILURES=0
HTTP_STATUS=""
HTTP_BODY=""
ERROR_FILE=$(mktemp)
trap 'rm -f "$ERROR_FILE"' EXIT

log() { printf '%s %s\n' "$(date -u +%H:%M:%S)" "$*" >&2; }
fail() { log "ERROR: $*"; FAILURES=$((FAILURES + 1)); }
die() { log "FATAL: $*"; exit 2; }

usage() {
	sed -n '/^# Usage:/,/^# Exit code/p' "$0" | sed 's/^# \{0,1\}//'
	exit 2
}

sha256() {
	if command -v sha256sum >/dev/null 2>&1; then
		sha256sum "$1" | cut -d' ' -f1
	else
		shasum -a 256 "$1" | cut -d' ' -f1
	fi
}

file_size() { wc -c < "$1" | tr -d ' '; }

# ---------------------------------------------------------------------------------------------------------------------
# HTTP helpers
# ---------------------------------------------------------------------------------------------------------------------

# Performs a request and sets HTTP_STATUS and HTTP_BODY. Arguments are passed to curl. Must not be called in
# a command substitution - the variables would not survive the subshell.
http() {
	local out
	out=$(mktemp)
	if HTTP_STATUS=$(curl "${CURL_OPTS[@]}" -o "$out" -w '%{http_code}' "$@"); then
		HTTP_BODY=$(cat "$out")
	else
		# curl printed the reason to stderr; the body says what failed, so that no error ends up empty
		HTTP_STATUS="000"
		HTTP_BODY="no response from ${*: -1}"
	fi
	rm -f "$out"
}

# Records the reason of the last failure - functions run in command substitutions, so a variable would be lost.
set_error() { printf '%s' "$*" > "$ERROR_FILE"; }
last_error() { cat "$ERROR_FILE" 2>/dev/null; }

api_base() {
	case "$API" in
		rest) printf '%s/rest/system' "$URL" ;;
		graphql) printf '%s/gql/system' "$URL" ;;
	esac
}

# Runs a GraphQL document with variables (JSON) and prints `data`; fails on errors.
gql() {
	local query="$1" variables="${2-}" body response
	# no `${2:-{\}}` - the bash 3.2 of macOS keeps the backslash and sends `{\}` as the variables
	[[ -n "$variables" ]] || variables='{}'
	body=$(jq -n --arg q "$query" --argjson v "$variables" '{query: $q, variables: $v}')
	http -X POST -H 'Content-Type: application/json' -H 'Accept: application/json' \
		--data-binary "$body" "$(api_base)"
	response=$HTTP_BODY
	if [[ "$HTTP_STATUS" != 200 ]] ||
		[[ "$(jq -r 'has("errors") and (.errors | length > 0)' <<<"$response")" == true ]]; then
		local message
		message=$(jq -r '[.errors[]?.message] | join("; ")' <<<"$response" 2>/dev/null)
		set_error "${message:-HTTP $HTTP_STATUS: $response}"
		return 1
	fi
	jq -c '.data' <<<"$response"
}

rest() {
	local method="$1" path="$2"; shift 2
	http -X "$method" -H 'Accept: application/json' "$@" "$(api_base)$path"
}

# ---------------------------------------------------------------------------------------------------------------------
# API operations (normalized output across REST and GraphQL)
# ---------------------------------------------------------------------------------------------------------------------

# Prints one line per catalog: <name> <state> <readOnly> <unusable>
list_catalogs() {
	local data
	if [[ "$API" == rest ]]; then
		rest GET /catalogs; data=$HTTP_BODY
		[[ "$HTTP_STATUS" == 200 ]] || { set_error "HTTP $HTTP_STATUS: $data"; return 1; }
		jq -r '.[] | "\(.name) \(.catalogState) \(.readOnly // false) \(.unusable // false)"' <<<"$data"
	else
		data=$(gql 'query { catalogs { __typename ... on Catalog { name catalogState readOnly }
			... on UnusableCatalog { name catalogState readOnly } } }') || return 1
		jq -r '.catalogs[]
			| "\(.name) \(.catalogState) \(.readOnly // false) \(.__typename == "UnusableCatalog")"' <<<"$data"
	fi
}

catalog_state() {
	local catalogs
	catalogs=$(list_catalogs) || return 1
	awk -v n="$1" '$1 == n { print $2 }' <<<"$catalogs"
}

# Starts a backup and prints the task status JSON.
start_backup() {
	local catalog="$1" data
	if [[ "$API" == rest ]]; then
		if [[ "$FULL" == true ]]; then
			rest POST "/catalogs-async/$catalog/actions/full-backup"; data=$HTTP_BODY
		else
			rest POST "/catalogs-async/$catalog/actions/backup" -H 'Content-Type: application/json' \
				--data-binary "{\"includingWal\": $INCLUDE_WAL}"
			data=$HTTP_BODY
		fi
		[[ "$HTTP_STATUS" == 202 ]] || { set_error "HTTP $HTTP_STATUS: $data"; return 1; }
		printf '%s' "$data"
	else
		if [[ "$FULL" == true ]]; then
			data=$(gql 'mutation($c: String!) { t: fullBackupCatalog(name: $c) { taskId } }' \
				"$(jq -n --arg c "$catalog" '{c: $c}')") || return 1
		else
			data=$(gql 'mutation($c: String!, $w: Boolean) {
				t: backupCatalog(name: $c, includingWal: $w) { taskId } }' \
				"$(jq -n --arg c "$catalog" --argjson w "$INCLUDE_WAL" '{c: $c, w: $w}')") || return 1
		fi
		jq -c '.t' <<<"$data"
	fi
}

# Prints the task status JSON (simplifiedState, progress, publicExceptionMessage, resultFile),
# or nothing with status 3 when the task is unknown.
get_task() {
	local taskId="$1" data
	if [[ "$API" == rest ]]; then
		rest GET "/tasks/$taskId"; data=$HTTP_BODY
		[[ "$HTTP_STATUS" == 404 ]] && return 3
		[[ "$HTTP_STATUS" == 200 ]] || { set_error "HTTP $HTTP_STATUS: $data"; return 1; }
		printf '%s' "$data"
	else
		data=$(gql 'query($t: UUID!) { task(taskId: $t) { simplifiedState progress publicExceptionMessage
			resultFile { fileId totalSizeInBytes } } }' "$(jq -n --arg t "$taskId" '{t: $t}')") || return 1
		[[ "$(jq -r '.task' <<<"$data")" == null ]] && return 3
		jq -c '.task' <<<"$data"
	fi
}

# Waits until the task ends and prints its final status JSON.
await_task() {
	local taskId="$1" started status rc misses=0 errors=0
	started=$(date +%s)
	while true; do
		status=$(get_task "$taskId"); rc=$?
		if [[ $rc == 3 ]]; then
			# the lookup is not atomic with the purge of the task queue on the server - retry once
			misses=$((misses + 1))
			[[ $misses -ge 2 ]] && { set_error "task $taskId is not known to the server"; return 1; }
		elif [[ $rc != 0 ]]; then
			# a transient failure of one poll must not abandon a task that keeps running on the server
			errors=$((errors + 1))
			(( errors >= 5 )) && return 1
		else
			errors=0
			misses=0
			case "$(jq -r '.simplifiedState' <<<"$status")" in
				FINISHED | FAILED) printf '%s' "$status"; return 0 ;;
			esac
		fi
		(( $(date +%s) - started > TIMEOUT )) && { set_error "timed out waiting for task $taskId"; return 1; }
		sleep "$POLL_INTERVAL"
	done
}

download_file() {
	local fileId="$1" target="$2"
	curl "${CURL_OPTS[@]}" --fail -o "$target" "$(api_base)/files/$fileId/content"
}

delete_file() {
	local fileId="$1"
	if [[ "$API" == rest ]]; then
		rest DELETE "/files/$fileId"
		[[ "$HTTP_STATUS" == 204 ]]
	else
		gql 'mutation($f: UUID!) { deleteFile(fileId: $f) }' "$(jq -n --arg f "$fileId" '{f: $f}')" >/dev/null
	fi
}

# Starts an engine operation on a catalog and prints its progress id.
#   activate <name> | alive <name> | replace <nameToBeReplaced> <nameToBeReplacedWith> | delete <name>
engine_operation() {
	local op="$1" data
	if [[ "$API" == rest ]]; then
		case "$op" in
			# REST switches an inactive catalog to active and a warming-up one to alive by the same request
			activate | alive) rest PATCH "/catalogs-async/$2" -H 'Content-Type: application/json' \
				--data-binary '{"state": "ALIVE"}'; data=$HTTP_BODY ;;
			replace) rest POST "/catalogs-async/$3/actions/replace/$2"; data=$HTTP_BODY ;;
			delete) rest DELETE "/catalogs-async/$2"; data=$HTTP_BODY ;;
		esac
		[[ "$HTTP_STATUS" == 202 ]] || { set_error "HTTP $HTTP_STATUS: $data"; return 1; }
		jq -r '.progressId' <<<"$data"
	else
		case "$op" in
			activate) data=$(gql 'mutation($n: String!) { o: activateCatalogWithProgress(name: $n) { progressId } }' \
				"$(jq -n --arg n "$2" '{n: $n}')") ;;
			alive) data=$(gql 'mutation($n: String!) { o: makeCatalogAliveWithProgress(name: $n) { progressId } }' \
				"$(jq -n --arg n "$2" '{n: $n}')") ;;
			replace) data=$(gql 'mutation($a: String!, $b: String!) { o: replaceCatalogWithProgress(nameToBeReplaced: $a,
				nameToBeReplacedWith: $b) { progressId } }' "$(jq -n --arg a "$2" --arg b "$3" '{a: $a, b: $b}')") ;;
			delete) data=$(gql 'mutation($n: String!) { o: deleteCatalogIfExistsWithProgress(name: $n) { progressId } }' \
				"$(jq -n --arg n "$2" '{n: $n}')") ;;
		esac
		[[ $? == 0 ]] || return 1
		jq -r '.o.progressId' <<<"$data"
	fi
}

# Waits until the engine operation ends; fails with its error code and message.
await_engine_operation() {
	local progressId="$1" started data
	started=$(date +%s)
	while true; do
		if [[ "$API" == rest ]]; then
			rest GET "/catalogs-async/progress/$progressId"; data=$HTTP_BODY
			if [[ "$HTTP_STATUS" == 404 ]]; then
				set_error "the outcome of operation $progressId is no longer known - check the catalog state"
				return 1
			fi
			[[ "$HTTP_STATUS" == 200 ]] || { set_error "HTTP $HTTP_STATUS: $data"; return 1; }
		else
			data=$(gql 'query($p: UUID!) {
				s: engineMutationProgress(progressId: $p) { finished failed errorCode publicMessage } }' \
				"$(jq -n --arg p "$progressId" '{p: $p}')") || return 1
			data=$(jq -c '.s' <<<"$data")
			if [[ "$data" == null ]]; then
				set_error "the outcome of operation $progressId is no longer known - check the catalog state"
				return 1
			fi
		fi
		if [[ "$(jq -r '.failed' <<<"$data")" == true ]]; then
			set_error "$(jq -r '"\(.errorCode // "-"): \(.publicMessage)"' <<<"$data")"
			return 1
		fi
		[[ "$(jq -r '.finished' <<<"$data")" == true ]] && return 0
		(( $(date +%s) - started > TIMEOUT )) && { set_error "timed out waiting for operation $progressId"; return 1; }
		sleep "$POLL_INTERVAL"
	done
}

# Uploads the archive in chunks with offsets and prints the id of the restore task.
upload_archive() {
	local file="$1" catalog="$2" size offset=0 index=0 fileId="" attempt response read taskId chunk query
	size=$(file_size "$file")
	chunk=$(mktemp)
	while (( offset < size )); do
		dd if="$file" of="$chunk" bs="$CHUNK_SIZE" skip="$index" count=1 2>/dev/null
		attempt=0
		while true; do
			query="name=$catalog&totalSizeInBytes=$size&offset=$offset"
			[[ -n "$fileId" ]] && query="$query&fileId=$fileId"
			http -X POST -H 'Content-Type: application/octet-stream' -H 'Accept: application/json' \
				--data-binary @"$chunk" "$(api_base)/catalogs-async/restore-upload?$query"
			response=$HTTP_BODY
			if [[ "$HTTP_STATUS" == 200 ]]; then
				break
			fi
			attempt=$((attempt + 1))
			# a repeated first chunk starts a new upload - the server discards the orphaned one after 10 minutes;
			# network errors, 5xx and a refused offset (the size was still changing) are retried with a back-off,
			# any other refusal (e.g. a taken catalog name) is final
			if [[ "$HTTP_STATUS" == 000 || "$HTTP_STATUS" == 5* ||
				( "$HTTP_STATUS" == 400 && "$response" == *"starts at offset"* ) ]] &&
				(( attempt < CHUNK_ATTEMPTS )); then
				sleep $((1 << (attempt - 1)))
				continue
			fi
			rm -f "$chunk"
			set_error "chunk at offset $offset refused: HTTP $HTTP_STATUS: $response"
			return 1
		done
		fileId=$(jq -r '.fileId' <<<"$response")
		taskId=$(jq -r '.task.taskId' <<<"$response")
		read=$(jq -r '.read | tonumber' <<<"$response")
		offset=$read
		index=$((offset / CHUNK_SIZE))
		if (( offset % CHUNK_SIZE != 0 )) && (( offset < size )); then
			rm -f "$chunk"
			set_error "unexpected number of bytes received by the server ($offset)"
			return 1
		fi
	done
	rm -f "$chunk"
	printf '%s' "$taskId"
}

# ---------------------------------------------------------------------------------------------------------------------
# backup
# ---------------------------------------------------------------------------------------------------------------------

do_backup() {
	local started stamp target catalogs line name state readOnly unusable results="{}"
	started=$(date -u +%Y-%m-%dT%H:%M:%SZ)
	stamp=$(date -u +%Y-%m-%dT%H-%M-%SZ)
	target="$DIR/$stamp"
	# the folder is created only once the server answered, so a failed start leaves no empty backup behind
	catalogs=$(list_catalogs) || die "cannot list catalogs: $(last_error)"
	mkdir -p "$target" || die "cannot create $target"
	log "Backing up into $target"
	while read -r name state readOnly unusable; do
		[[ -z "$name" ]] && continue
		if (( ${#CATALOGS[@]} > 0 )) && ! printf '%s\n' "${CATALOGS[@]}" | grep -qxF "$name"; then
			continue
		fi
		if [[ "$unusable" == true ]]; then
			log "Skipping $name: the catalog is unusable"; continue
		elif [[ "$state" != ALIVE && "$state" != WARMING_UP ]]; then
			log "Skipping $name: the catalog is $state"; continue
		elif [[ "$readOnly" == true ]]; then
			log "Skipping $name: a read-only catalog cannot be backed up"; continue
		fi
		results=$(jq --arg n "$name" --argjson r "$(backup_catalog "$name" "$target")" '.[$n] = $r' <<<"$results")
	done <<<"$catalogs"

	jq -n --arg s "$started" --arg e "$(date -u +%Y-%m-%dT%H:%M:%SZ)" --arg url "$URL" --arg api "$API" \
		--argjson full "$FULL" --argjson wal "$INCLUDE_WAL" --argjson c "$results" \
		'{started: $s, finished: $e, server: $url, api: $api, full: $full, includingWal: $wal, catalogs: $c}' \
		> "$target/manifest.json"
	# the catalogs were backed up in command substitutions, so their failures are counted from the manifest
	FAILURES=$((FAILURES + $(jq '[.catalogs[] | select(.status != "ok")] | length' "$target/manifest.json")))
	for name in ${CATALOGS[@]+"${CATALOGS[@]}"}; do
		if ! grep -q "^$name " <<<"$catalogs"; then
			fail "$name: no such catalog"
		fi
	done
	log "Summary:"
	jq -r '.catalogs | to_entries[]
		| "  \(.key): \(.value.status)\(if .value.message then " - " + .value.message else "" end)"' \
		"$target/manifest.json" >&2
}

# Backs up one catalog and prints its manifest entry.
backup_catalog() {
	local name="$1" target="$2" attempt=0 task taskId status message fileId size actual hash
	while true; do
		attempt=$((attempt + 1))
		log "Backing up $name (attempt $attempt)"
		task=$(start_backup "$name") || { fail "$name: $(last_error)"; entry_failed "$(last_error)"; return; }
		taskId=$(jq -r '.taskId' <<<"$task")
		status=$(await_task "$taskId") || { fail "$name: $(last_error)"; entry_failed "$(last_error)"; return; }
		if [[ "$(jq -r '.simplifiedState' <<<"$status")" == FINISHED ]]; then
			break
		fi
		message=$(jq -r '.publicExceptionMessage // "unknown failure"' <<<"$status")
		# the size limit of the export storage is deterministic - repeating cannot help
		if [[ "$message" == *.sizeLimitBytes* ]] || (( attempt >= BACKUP_ATTEMPTS )); then
			fail "$name: $message"; entry_failed "$message"; return
		fi
		log "$name: backup failed ($message), retrying"
	done

	fileId=$(jq -r '.resultFile.fileId' <<<"$status")
	size=$(jq -r '.resultFile.totalSizeInBytes | tonumber' <<<"$status")
	download_file "$fileId" "$target/$name.zip.part" || {
		fail "$name: download failed"; entry_failed "download failed"; return;
	}
	actual=$(file_size "$target/$name.zip.part")
	if [[ "$actual" != "$size" ]]; then
		fail "$name: downloaded $actual bytes instead of $size"; entry_failed "incomplete download"; return
	fi
	hash=$(sha256 "$target/$name.zip.part")
	mv "$target/$name.zip.part" "$target/$name.zip"
	delete_file "$fileId" || log "WARNING: $name: the archive could not be deleted on the server"
	log "$name: $size bytes, sha256 $hash"
	jq -nc --arg f "$name.zip" --argjson s "$size" --arg h "$hash" '{status: "ok", file: $f, size: $s, sha256: $h}'
}

entry_failed() { jq -nc --arg m "$1" '{status: "failed", message: $m}'; }

# ---------------------------------------------------------------------------------------------------------------------
# restore
# ---------------------------------------------------------------------------------------------------------------------

choose_snapshot() {
	local snapshots=() choice
	if compgen -G "$DIR/*.zip" >/dev/null; then
		printf '%s' "$DIR"; return
	fi
	if [[ -n "$SNAPSHOT" ]]; then
		[[ -d "$DIR/$SNAPSHOT" ]] || die "backup $SNAPSHOT not found in $DIR"
		printf '%s' "$DIR/$SNAPSHOT"; return
	fi
	while IFS= read -r choice; do
		snapshots+=("$choice")
	done < <(find "$DIR" -mindepth 1 -maxdepth 1 -type d -exec basename {} \; | sort)
	(( ${#snapshots[@]} > 0 )) || die "no backups found in $DIR"
	log "Available backups (choose one with --snapshot):"
	for choice in "${snapshots[@]}"; do
		if [[ -f "$DIR/$choice/manifest.json" ]]; then
			jq -r --arg s "$choice" '"  \($s): \(.catalogs | length) " +
				(if (.catalogs | length) == 1 then "catalog" else "catalogs" end) + ", " +
				(if .full then "full" else "snapshot" end) + ", " +
				(if ([.catalogs[].status] | all(. == "ok")) then "complete" else "INCOMPLETE" end)' \
				"$DIR/$choice/manifest.json" >&2
		else
			printf '  %s: no manifest\n' "$choice" >&2
		fi
	done
	if [[ -t 0 && -t 2 ]]; then
		# interactive choice only on a terminal - a script in cron must never pick a backup on its own
		read -r -p "Backup to restore: " choice
		[[ -d "$DIR/$choice" ]] || die "backup $choice not found"
		printf '%s' "$DIR/$choice"; return
	fi
	exit 1
}

do_restore() {
	local source manifest="" file name size hash
	source=$(choose_snapshot) || exit $?
	# an unreachable server would otherwise look like a server without catalogs
	list_catalogs >/dev/null || die "cannot list catalogs: $(last_error)"
	log "Restoring from $source"
	if [[ -f "$source/manifest.json" ]]; then
		manifest="$source/manifest.json"
		if [[ -z "$SNAPSHOT" && "$(jq -r '[.catalogs[].status] | all(. == "ok")' "$manifest")" != true && -t 0 ]]; then
			read -r -p "The backup is incomplete, restore the complete catalogs anyway? [y/N] " file
			[[ "$file" == y || "$file" == Y ]] || exit 1
		fi
		jq -r '.catalogs | to_entries[] | select(.value.status != "ok") | .key' "$manifest" | while read -r name; do
			log "WARNING: skipping $name - its backup failed"
		done
	else
		log "WARNING: no manifest in $source - the integrity of the archives is not verified"
	fi

	for file in "$source"/*.zip "$source"/*.zip.part; do
		[[ -e "$file" ]] || continue
		name=$(basename "$file"); name="${name%.part}"; name="${name%.zip}"
		if [[ "$file" == *.part ]]; then
			log "WARNING: ignoring incomplete download $(basename "$file")"; continue
		fi
		if (( ${#CATALOGS[@]} > 0 )) && ! printf '%s\n' "${CATALOGS[@]}" | grep -qxF "$name"; then
			continue
		fi
		if [[ -n "$manifest" ]]; then
			if [[ "$(jq -r --arg n "$name" '.catalogs[$n].status // "missing"' "$manifest")" != ok ]]; then
				[[ "$(jq -r --arg n "$name" '.catalogs | has($n)' "$manifest")" == false ]] && \
					log "WARNING: ignoring $(basename "$file") - it is not in the manifest"
				continue
			fi
			size=$(jq -r --arg n "$name" '.catalogs[$n].size' "$manifest")
			hash=$(jq -r --arg n "$name" '.catalogs[$n].sha256' "$manifest")
			if [[ "$(file_size "$file")" != "$size" || "$(sha256 "$file")" != "$hash" ]]; then
				fail "$name: the archive does not match the manifest - it was damaged or changed"; continue
			fi
		fi
		restore_catalog "$file" "$name"
	done
}

restore_catalog() {
	local file="$1" name="$2" state target taskId status progressId
	state=$(catalog_state "$name") || { fail "$name: cannot list catalogs: $(last_error)"; return; }
	target="$name"
	if [[ -n "$state" ]]; then
		case "$ON_CONFLICT" in
			fail) fail "$name: the catalog already exists (use --on-conflict skip or replace)"; return ;;
			skip)
				log "$name: exists, leaving it as it is"
				[[ "$state" == INACTIVE ]] && activate "$name"
				return ;;
			replace) target="${name}_restore_$(date -u +%Y%m%d%H%M%S)" ;;
		esac
	fi

	log "$name: uploading $(file_size "$file") bytes as $target"
	taskId=$(upload_archive "$file" "$target") || { fail "$name: $(last_error)"; return; }
	status=$(await_task "$taskId") || { fail "$name: $(last_error)"; return; }
	if [[ "$(jq -r '.simplifiedState' <<<"$status")" != FINISHED ]]; then
		fail "$name: restore failed: $(jq -r '.publicExceptionMessage // "unknown failure"' <<<"$status")"; return
	fi
	if ! activate "$target"; then
		if [[ "$target" != "$name" ]]; then
			# the temporary catalog would otherwise stay behind - the original one is untouched
			progressId=$(engine_operation delete "$target") && await_engine_operation "$progressId"
		fi
		return
	fi

	if [[ "$target" != "$name" ]]; then
		log "$name: replacing the existing catalog"
		if ! progressId=$(engine_operation replace "$name" "$target") || ! await_engine_operation "$progressId"; then
			fail "$name: replace failed: $(last_error) - the original catalog was left untouched"
			progressId=$(engine_operation delete "$target") && await_engine_operation "$progressId"
			return
		fi
	fi
	log "$name: restored"
}

activate() {
	local name="$1" progressId
	progressId=$(engine_operation activate "$name") && await_engine_operation "$progressId" || {
		fail "$name: activation failed: $(last_error)"; return 1;
	}
	# a catalog backed up during warm-up comes back warming up - one more ALIVE makes it alive
	if [[ "$(catalog_state "$name")" == WARMING_UP ]]; then
		progressId=$(engine_operation alive "$name") && await_engine_operation "$progressId" || {
			fail "$name: switching to ALIVE failed: $(last_error)"; return 1;
		}
	fi
}

# ---------------------------------------------------------------------------------------------------------------------
# main
# ---------------------------------------------------------------------------------------------------------------------

[[ $# -gt 0 ]] || usage
COMMAND="$1"; shift
while [[ $# -gt 0 ]]; do
	case "$1" in
		--api) API="$2"; shift 2 ;;
		--url) URL="${2%/}"; shift 2 ;;
		--dir) DIR="${2%/}"; shift 2 ;;
		--catalog) CATALOGS+=("$2"); shift 2 ;;
		--full) FULL=true; shift ;;
		--include-wal) INCLUDE_WAL=true; shift ;;
		--snapshot) SNAPSHOT="$2"; shift 2 ;;
		--on-conflict) ON_CONFLICT="$2"; shift 2 ;;
		--cacert) CURL_OPTS+=(--cacert "$2"); shift 2 ;;
		--insecure) CURL_OPTS+=(--insecure); shift ;;
		--cert) CURL_OPTS+=(--cert "$2"); shift 2 ;;
		--key) CURL_OPTS+=(--key "$2"); shift 2 ;;
		--poll-interval) POLL_INTERVAL="$2"; shift 2 ;;
		--timeout) TIMEOUT="$2"; shift 2 ;;
		--chunk-size) CHUNK_SIZE="$2"; shift 2 ;;
		-h | --help) usage ;;
		*) die "unknown option $1" ;;
	esac
done

for tool in curl jq dd; do command -v "$tool" >/dev/null 2>&1 || die "$tool is required"; done
command -v sha256sum >/dev/null 2>&1 || command -v shasum >/dev/null 2>&1 || die "sha256sum or shasum is required"
[[ "$API" == rest || "$API" == graphql ]] || die "--api must be rest or graphql"
[[ -n "$URL" ]] || die "--url is required"
[[ -n "$DIR" ]] || die "--dir is required"
[[ "$ON_CONFLICT" =~ ^(fail|skip|replace)$ ]] || die "--on-conflict must be fail, skip or replace"

case "$COMMAND" in
	backup) do_backup ;;
	restore) [[ -d "$DIR" ]] || die "$DIR does not exist"; do_restore ;;
	*) usage ;;
esac

if (( FAILURES > 0 )); then
	log "$FAILURES failure(s)"
	exit 1
fi
