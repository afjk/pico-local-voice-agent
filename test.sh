#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
source tools/common.sh
out=$(mktemp -d "$w/test.XXXXXX")
javac --release 8 -Xlint:-options -encoding UTF-8 -d "$out" core/{Vad,Anticipation,Conversation,Phrase}.java demo/ModelFiles.java tests/*.java
java -cp "$out" jp.localvoice.core.VadTest
java -cp "$out" jp.localvoice.core.PolicyTest
java -cp "$out" jp.localvoice.core.ConversationTest
java -cp "$out" jp.localvoice.demo.ModelFilesTest

# Verify model selection for both demos without downloading any weights.
for pdd in 2 4; do
    (
        set -- "$pdd"
        source tools/model-set.sh
        [[ "$llm" == 1.7b && "$dir" == "$w/pdd$pdd" && "$manifest" == "$(cat "models$pdd.sha256")" ]]
        original="$manifest"
        original_sha="$qwen_sha"
        set -- "$pdd" 4b
        source tools/model-set.sh
        [[ "$dir" == "$w/pdd$pdd-4b" && "$qwen_sha" != "$original_sha" && ${#qwen_sha} -eq 64 ]]
        [[ "${manifest/$qwen_sha/$original_sha}" == "$original" ]]
    )
done
if (set -- 2 invalid; source tools/model-set.sh) 2>/dev/null; then
    echo "Unexpected model accepted" >&2
    exit 1
fi
echo "PDD2/PDD4 model selection OK"
