#!/bin/sh
#
#
#                         _ _        ____  ____
#               _____   _(_) |_ __ _|  _ \| __ )
#              / _ \ \ / / | __/ _` | | | |  _ \
#             |  __/\ V /| | || (_| | |_| | |_) |
#              \___| \_/ |_|\__\__,_|____/|____/
#
#   Copyright (c) 2023-2024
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

set -e

if [ "$1" = "" ]; then
    # the --add-opens set matches docker/entrypoint.sh and evita_server/run-server.sh: on JDK 21 the Byte Buddy
    # inside evita-server.jar injects classes reflectively, so without java.lang every entity proxy of a schema
    # expression fails
    set -x
    exec java \
        --add-modules jdk.incubator.vector \
        --add-opens java.base/jdk.internal.misc=ALL-UNNAMED \
        --add-opens java.base/java.lang=ALL-UNNAMED \
        --add-opens java.base/java.lang.invoke=ALL-UNNAMED \
        --add-opens java.base/java.math=ALL-UNNAMED \
        --add-opens java.base/java.util=ALL-UNNAMED \
        $EVITA_JAVA_OPTS \
        -jar "evita-server.jar" \
        "storage.storageDirectory=data" \
        "api.certificate.folderPath=certificates" \
        "logback.configurationFile=logback.xml" \
        $EVITA_ARGS
else
    exec "$@"
fi
