#!/usr/bin/env bash
set -Eeuo pipefail
help() {
    cat <<'EOF'
Usage: bash scripts/demo.sh [all|E01|...|E10] [options]
  --gateway URL --kubernetes URL --prometheus URL --model-registry URL
  --timeout SECONDS --http-timeout SECONDS --poll SECONDS --evidence-dir DIR
Defaults: all, ports 18080–18083, timeout 60, HTTP timeout 8, poll 1.
Exit 0: pass; 1: failed check; 2: usage or missing dependency.
EOF
}
root=$(cd -- "$(dirname -- "$0")/.." && pwd)
gateway=${PROP_DEMO_GATEWAY_URL:-http://127.0.0.1:18080}
kube=${PROP_DEMO_KUBERNETES_URL:-http://127.0.0.1:18081}
prom=${PROP_DEMO_PROMETHEUS_URL:-http://127.0.0.1:18082}
registry=${PROP_DEMO_MODEL_REGISTRY_URL:-http://127.0.0.1:18083}
timeout=60 http_timeout=8 poll=1 evidence="$root/docs/evidence" selection=all
while (($#)); do
    case "$1" in
        -h|--help) help; exit 0 ;;
        all|E0[1-9]|E10) selection=$1; shift ;;
        --gateway|--kubernetes|--prometheus|--model-registry|--timeout|--http-timeout|--poll|--evidence-dir)
            (($# >= 2)) || { help >&2; exit 2; }
            case "$1" in
                --gateway) gateway=$2 ;; --kubernetes) kube=$2 ;; --prometheus) prom=$2 ;;
                --model-registry) registry=$2 ;; --timeout) timeout=$2 ;; --http-timeout) http_timeout=$2 ;;
                --poll) poll=$2 ;; --evidence-dir) evidence=$2 ;;
            esac
            shift 2 ;;
        *) help >&2; exit 2 ;;
    esac
done
for value in "$timeout" "$http_timeout" "$poll"; do
    [[ $value =~ ^[1-9][0-9]{0,4}$ ]] || { help >&2; exit 2; }
done
for base in gateway kube prom registry; do
    [[ ${!base} =~ ^https?://[^/@?#]+(/[^@?#]*)?$ ]] || { printf 'Invalid %s URL\n' "$base" >&2; exit 2; }
    printf -v "$base" '%s' "${!base%/}"
done
for dep in curl jq; do command -v "$dep" >/dev/null || { printf 'Missing %s\n' "$dep" >&2; exit 2; }; done

cases="$root/scripts/demo-cases.json"
mkdir -p -- "$evidence"
out=$(mktemp -d "$evidence/m8-bash-$(date -u +%Y%m%dT%H%M%SZ)-XXXXXX")
trace="$out/http.jsonl" rows="$out/.rows" reply="$out/.response"
touch "$trace" "$rows"
case_id=SETUP phase=setup start_ms= error= forecast=null plan=null operation=null
policy=null initial=null final=null prerequisite=null expected=null fixture=null
printf 'Evidence %s\n' "$out"

die() { error=$1; printf '%s %s\n' "$case_id" "$error" >&2; exit 1; }
check() { jq -e "$@" >/dev/null || die "Assertion failed: ${*: -1}"; }

request() {
    local method=$1 base=$2 path=$3 allowed=$4 data=${5:-null} record=${6:-yes} limit=${7:-$http_timeout}
    local -a args=(--silent --show-error --connect-timeout "$limit" --max-time "$limit"
                   -X "$method" -H 'Accept: application/json' -o "$reply" -w '%{http_code}')
    if [[ $data != null ]]; then args+=(-H 'Content-Type: application/json' --data "$data"); fi
    status=$(curl -q "${args[@]}" -- "$base$path") || die "$method $path transport failure; check the deployment before retrying"
    response=null
    if [[ -s $reply ]]; then response=$(jq -ce '.' "$reply") || die "$method $path invalid JSON"; fi
    if [[ $record == yes ]]; then
        jq -nc --arg case "$case_id" --arg phase "$phase" --arg method "$method" --arg path "$path" \
            --argjson status "$status" --argjson request "$data" --argjson response "$response" \
            '{$case,$phase,$method,$path,$status,$request,$response}' >>"$trace"
    fi
    [[ " $allowed " == *" $status "* ]] || die "$method $path returned HTTP $status, expected $allowed"
}

read_state() {
    request GET "$kube" /stub/v1/clusters/demo-cluster/deployments/shop/order-service 200
    check '.namespace=="shop" and .deploymentName=="order-service" and .applicationName=="online-store"
        and (.desiredReplicas|type)=="number" and (.readyReplicas|type)=="number"' <<<"$response"
    state=$(jq -c '{desired:.desiredReplicas,ready:.readyReplicas}' <<<"$response")
}

idle() {
    request GET "$gateway" /api/v1/operations 200 null no
    check 'type=="array" and all(.[]; .status!="ACTIVE")' <<<"$response"
    # Ignore expired historical plans, including the preserved M7 rejection by Execution.
    request GET "$gateway" /api/v1/plans 200 null no
    check --arg now "$(date -u +%FT%TZ)" 'type=="array" and all(.[]; .status!="EXECUTING"
        and (.status!="PLANNED" or (.expiresAt|sub("\\.[0-9]+Z$";"Z")) < $now))' <<<"$response"
}

configure_policy() {
    local settings=$1 data
    idle
    request GET "$gateway" "/api/v1/policies/$workload" '200 404'
    if [[ $status == 404 ]]; then
        check '.code=="NOT_FOUND"' <<<"$response"
        data=$(jq -nc --arg workloadId "$workload" --argjson settings "$settings" '{$workloadId,$settings}')
        request POST "$gateway" /api/v1/policies '201 409' "$data"
        if [[ $status == 409 ]]; then
            check '.code=="ALREADY_EXISTS"' <<<"$response"
            request PUT "$gateway" "/api/v1/policies/$workload" 200 "$settings"
        fi
    else
        request PUT "$gateway" "/api/v1/policies/$workload" 200 "$settings"
    fi
    policy=$response
    check --arg w "$workload" --argjson p "$settings" '.workloadId==$w and .policyId!=null and .settings==$p' <<<"$policy"
    printf '  Policy %s\n' "$policy"
}

configure_state() {
    local wanted=$1 fail=$2 data
    idle
    data=$(jq -nc --argjson s "$wanted" --argjson fail "$fail" \
        '{clusterRef:"demo-cluster",namespace:"shop",deploymentName:"order-service",desiredReplicas:$s.desired,
          readyReplicas:$s.ready,readinessDelaySeconds:3,failReadiness:$fail}')
    request PUT "$kube" /stub/v1/fixtures 204 "$data"
    read_state
    check --argjson wanted "$wanted" '.==$wanted' <<<"$state"
    initial=$state
    printf '  Initial desired/ready %s\n' "$state"
}

configure_metrics() {
    fixture=$(jq -c '{clusterRef:"demo-cluster",namespace:"shop",deploymentName:"order-service",rps,
        cpuPercent:[30,40,50,60,70],networkBytesPerSecond:[10000,12000,14000,16000,18000],
        sampleAgeSeconds:.age,spacingSeconds:60}' <<<"$1")
    request PUT "$prom" /stub/v1/fixtures 204 "$fixture"
    printf '  Metric fixture %s\n' "$fixture"
}

run_forecast() {
    local want=$1 deadline remaining ps id corr last= terminal begin
    forecast=null plan=null operation=null final=null
    request POST "$gateway" /api/v1/forecasts/generate "$(jq -r .http <<<"$want")" \
        "$(jq -nc --arg workloadId "$workload" '{$workloadId}')"
    forecast=$response
    printf '  Forecast %s\n' "$forecast"
    check '(.correlationId|type=="string" and length>0)' <<<"$forecast"
    corr=$(jq -r .correlationId <<<"$forecast")
    begin=$SECONDS deadline=$((SECONDS + timeout))
    if [[ $status == 422 ]]; then
        check --argjson e "$want" '.status==422 and .code==$e.reason and (has("forecastId")|not)' <<<"$forecast"
    else
        check --arg w "$workload" --argjson e "$want" \
            '.status=="PUBLISHED" and .workloadId==$w and (.forecastId|type=="string" and length>0)
            and (.predictedRps|type=="number") and ((.predictedRps-$e.predictedRps)|fabs)<=([$e.predictedRps,1]|max)*1e-9' <<<"$forecast"
    fi
    while :; do
        remaining=$((deadline - SECONDS))
        ((remaining > 0)) || die 'Timed out waiting for plan evidence'
        request GET "$gateway" "/api/v1/plans?correlationId=$corr" 200 null yes "$((remaining < http_timeout ? remaining : http_timeout))"
        check 'type=="array" and length<=1' <<<"$response"
        if [[ $(jq -r .http <<<"$want") == 422 ]]; then
            check 'length==0' <<<"$response"
            ((SECONDS - begin >= 2)) && break
        else
            ps=$(jq -r '.[0].status // "PENDING"' <<<"$response")
            if [[ $ps != "$last" ]]; then printf '  Plan status %s\n' "$ps"; last=$ps; fi
            case "$ps" in
                COMPLETED|FAILED|REJECTED|NO_ACTION|EXPIRED) break ;;
                PENDING|PLANNED|EXECUTING) ;;
                *) die "Unexpected plan status $ps" ;;
            esac
        fi
        sleep "$((poll < remaining ? poll : remaining))"
    done
    if [[ $(jq -r .http <<<"$want") == 422 ]]; then
        request GET "$gateway" "/api/v1/operations?workloadId=$workload" 200 null no
        check --arg c "$corr" 'type=="array" and all(.[]; .correlationId != $c)' <<<"$response"
    else
        terminal=$(jq -c '.[0]' <<<"$response")
        check '(.planId|type=="string" and length>0)' <<<"$terminal"
        id=$(jq -r .planId <<<"$terminal")
        request GET "$gateway" "/api/v1/plans/$id" 200
        plan=$response
        check --argjson terminal "$terminal" --argjson e "$want" --argjson f "$forecast" \
            --argjson i "$identity" --argjson p "$policy" --argjson s "$initial" \
            '.==$terminal and .correlationId==$f.correlationId and .forecast.correlationId==$f.correlationId
             and .forecast.forecastId==$f.forecastId and .forecast.workload==$i and .policy==$p
             and .expectedState=={desiredReplicas:$s.desired,readyReplicas:$s.ready}
             and .status==$e.planStatus and .reason==$e.reason and .decision==$e.decision
             and .targetReplicas==$e.target and .warnings==$e.warnings
             and .publicationState==(if $e.operationStatus==null then "NOT_SENT" else "CONFIRMED" end)' <<<"$plan"
        printf '  Decision %s\n' "$(jq -c '{planId,decision,targetReplicas,status,reason,warnings}' <<<"$plan")"
        request GET "$gateway" "/api/v1/operations?planId=$id&workloadId=$workload" 200
        if [[ $(jq -r '.operationStatus // ""' <<<"$want") ]]; then
            check --argjson p "$plan" --argjson e "$want" \
                'length==1 and (.[0] | .operationId!=null and .planId==$p.planId
                 and .correlationId==$p.correlationId and .workload==$p.forecast.workload
                 and .status==$e.operationStatus and .reason==$e.reason and .targetReplicas==$e.target
                 and .completedAt==$p.completedAt
                 and .observedState=={desiredReplicas:$e.final.desired,readyReplicas:$e.final.ready})' <<<"$response"
            operation=$(jq -c '.[0]' <<<"$response")
            request GET "$gateway" "/api/v1/operations/$(jq -r .operationId <<<"$operation")" 200
            check --argjson o "$operation" '.==$o' <<<"$response"
            printf '  Operation %s\n' "$(jq -c '{operationId,status,reason,observedState}' <<<"$operation")"
        else
            check 'type=="array" and length==0' <<<"$response"
        fi
    fi
    read_state
    final=$state
    request GET "$gateway" "/api/v1/workloads/$workload" 200
    check --argjson i "$identity" --argjson f "$final" --argjson e "$want" \
        '$f==$e.final and .identity==$i and .authorized and .state=={desiredReplicas:$f.desired,readyReplicas:$f.ready}' <<<"$response"
    printf '  Final desired/ready %s\n' "$final"
}

wait_out_cooldown() {
    local deadline=$((SECONDS + 61 + timeout)) latest stamp epoch
    while :; do
        idle
        request GET "$gateway" "/api/v1/operations?workloadId=$workload" 200 null no
        check 'type=="array"' <<<"$response"
        latest=0
        while IFS= read -r stamp; do
            epoch=$(date -u -d "$stamp" +%s) || die 'Invalid completion timestamp'
            if ((epoch > latest)); then latest=$epoch; fi
        done < <(jq -r '.[]|select(.status=="COMPLETED")|.completedAt' <<<"$response")
        if (($(date -u +%s) >= latest + 61)); then break; fi
        ((SECONDS < deadline)) || die 'Prior cooldown did not elapse'
        sleep "$poll"
    done
}

result() {
    local outcome=$1 ms=$(( $(date -u +%s%3N) - start_ms ))
    jq -nc --arg id "$case_id" --arg result "$outcome" --arg error "$error" --argjson durationMs "$ms" \
        --argjson forecast "$forecast" --argjson plan "$plan" --argjson operation "$operation" --argjson policy "$policy" \
        --argjson initial "$initial" --argjson final "$final" --argjson expected "$expected" \
        --argjson fixture "$fixture" --argjson prerequisite "$prerequisite" \
        '{$id,$result,$durationMs,$expected,$initial,$final,$fixture,$policy,$forecast,$plan,$operation,$prerequisite,
          error:(if $error=="" then null else $error end)}' >>"$rows"
    printf '%s %s (%s ms)\n' "$case_id" "$outcome" "$ms"
    start_ms=
}

finish() {
    local rc=$?
    trap - EXIT
    set +e
    if ((rc != 0)); then
        error=${error:-Unexpected command or data failure}
        if [[ -n $start_ms ]]; then result FAIL; fi
    fi
    jq -s --slurpfile cases "$cases" --arg selected "$selection" --arg error "$error" --argjson status "$rc" '
        . as $observed | {result:(if $status==0 then "PASS" else "FAIL" end), selection:$selected,
        error:(if $error=="" then null else $error end),
        scenarios:[ $cases[0][] as $c | ($observed | map(select(.id==$c.id)) | first) //
            {id:$c.id,result:"NOT RUN",expected:$c.expected} ]}' "$rows" > "$out/results.json" || rc=1
    {
        printf '# PROP acceptance results\n\n'
        jq -r '"Overall **\(.result)**\n\n| Case | Result | Expected | Observed | Initial → final | ms |\n|---|---|---|---|---|---:|",
            (.scenarios[] | "| \(.id) | \(.result) | \(.expected.planStatus // .expected.reason) | \(.plan.status // .forecast.code // "—") | \(if .initial then "\(.initial.desired)/\(.initial.ready)" else "—" end) → \(if .final then "\(.final.desired)/\(.final.ready)" else "—" end) | \(.durationMs // "—") |")' "$out/results.json"
        printf '\nRequest and response evidence is in http.jsonl. IDs and fixtures are in results.json.\n'
    } >"$out/summary.md" || rc=1
    rm -f -- "$reply" "$rows"
    exit "$rc"
}
trap finish EXIT
trap 'exit 1' INT TERM

request GET "$gateway" /actuator/health 200
check '.status=="UP"' <<<"$response"
request POST "$gateway" /api/v1/clusters '201 409' '{"clusterRef":"demo-cluster","name":"Demo cluster"}'
if [[ $status == 409 ]]; then
    check '.code=="ALREADY_EXISTS"' <<<"$response"
    request GET "$gateway" /api/v1/clusters 200
    cluster=$(jq -c '[.[]|select(.clusterRef=="demo-cluster")]|if length==1 then .[0] else null end' <<<"$response")
else
    cluster=$response
fi
check '.clusterRef=="demo-cluster" and .name=="Demo cluster" and (.clusterId|type=="string" and length>0)' <<<"$cluster"
cluster_id=$(jq -r .clusterId <<<"$cluster")
request GET "$gateway" "/api/v1/workloads?clusterId=$cluster_id" 200
check 'type=="array" and ([.[]|select(.identity.namespace=="shop")|.identity.deploymentName]|sort)
    ==["inventory-service","order-service","payment-service"]' <<<"$response"
identity=$(jq -c '[.[]|select(.identity.deploymentName=="order-service" and .identity.namespace=="shop")]|.[0].identity' <<<"$response")
check --arg c "$cluster_id" '.clusterId==$c and .clusterRef=="demo-cluster" and .workloadId!=null and .applicationId!=null' <<<"$identity"
workload=$(jq -r .workloadId <<<"$identity")
app=$(jq -r .applicationId <<<"$identity")
request GET "$gateway" "/api/v1/applications/$app/topology" 200
check --argjson i "$identity" --arg a "$app" '.applicationId==$a and (.workloads|index($i))!=null
    and ([. as $t | $t.edges[] | select(.sourceWorkloadId==$i.workloadId) | .targetWorkloadId as $id
    | $t.workloads[] | select(.workloadId==$id) | .deploymentName]|sort)==["inventory-service","payment-service"]' <<<"$response"
request GET "$registry" /stub/v1/models/active 200
check '. == {modelId:"linear-trend-model",version:"1.0.0",type:"LINEAR_TREND",
    parameters:{windowSize:5,forecastHorizonSeconds:60}}' <<<"$response"

mapfile -t selected < <(jq -c --arg s "$selection" '.[]|select($s=="all" or .id==$s)' "$cases")
((${#selected[@]} > 0)) || die 'No scenarios loaded'
for spec in "${selected[@]}"; do
    start_ms=$(date -u +%s%3N)
    case_id=$(jq -r .id <<<"$spec"); phase=case
    forecast=null plan=null operation=null policy=null initial=null final=null prerequisite=null fixture=null
    expected=$(jq -c .expected <<<"$spec")
    printf '\n%s %s\n' "$case_id" "$(jq -r .description <<<"$spec")"
    settings=$(jq -c '{minReplicas:1,maxReplicas:10,maxRpsPerReplica:100,cooldownSeconds:.cooldown,enabled}' <<<"$spec")
    if [[ $case_id == E08 ]]; then
        printf '  Waiting for any prior cooldown to elapse\n'
        wait_out_cooldown
    fi
    configure_policy "$settings"
    if [[ $case_id == E08 ]]; then
        phase=cooldown-prerequisite
        base_case=$(jq -c '.[]|select(.id=="E02")' "$cases")
        configure_state "$(jq -c .initial <<<"$base_case")" false
        configure_metrics "$base_case"
        run_forecast "$(jq -c .expected <<<"$base_case")"
        prerequisite=$(jq -nc --argjson f "$forecast" --argjson p "$plan" --argjson o "$operation" \
            '{forecast:$f,plan:$p,operation:$o}')
        phase=case
        initial=$final
        stamp=$(jq -r .completedAt <<<"$operation")
        before=$(( $(date -u -d "$stamp" +%s) + 59 ))
    else
        configure_state "$(jq -c .initial <<<"$spec")" "$(jq -c .failReadiness <<<"$spec")"
    fi
    configure_metrics "$spec"
    if [[ $case_id == E08 ]] && (($(date -u +%s) >= before)); then die 'E08 prerequisite is too old'; fi
    run_forecast "$expected"
    result PASS
done
