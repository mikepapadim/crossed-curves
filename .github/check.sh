#!/usr/bin/env bash
# Starts the demo with the command given, asks it for crossing rates and for the verdict on the example, and compares them with known answers.
#   .github/check.sh "GPU (Metal)" ./run.sh --plain
set -euo pipefail
device=$1; shift
export PORT="${PORT:-8123}"
log=$(mktemp)
"$@" >"$log" 2>&1 &
pid=$!
trap 'kill $pid 2>/dev/null || true; grep -v "was removed and is ignored" "$log" | tail -60' EXIT
for _ in $(seq 600); do
    status=$(curl -s "http://127.0.0.1:$PORT/api/status" || true)
    case "$status" in *'"ready":true'*) break ;; esac
    case "$status" in *'"problem":""'* | '') ;; *) break ;; esac
    kill -0 $pid 2>/dev/null || break
    sleep 1
done
echo "$status"
case "$status" in *'"ready":true'*"$device"* | *"$device"*'"ready":true'*) ;; *) echo "expected $device"; exit 1 ;; esac
python3 - "$PORT" <<'P'
import json, sys, urllib.request
base = f'http://127.0.0.1:{sys.argv[1]}/api/'
def post(path, body, kind='application/json'):
    request = urllib.request.Request(base + path, body.encode(), {'Content-Type': kind})
    return json.load(urllib.request.urlopen(request, timeout=600))
# 10,000 trials with seed 1; devices differ by rounding in a few of them
for smoother, patients, low, high in (('muhaz', 300, .395, .420), ('muhaz', 1000, .408, .438), ('bshazard', 300, .289, .316), ('bshazard', 1000, .238, .267)):
    for again in range(2):
        r = post('simulate', json.dumps({'patients': patients, 'smoother': smoother, 'trials': 10000}))
    print(f"{smoother}, {patients} per arm: {r['crossed']} of 10,000 cross, {10000 / r['seconds']:,.0f} trials a second on the {r['device']}")
    assert low < r['rate'] < high
table = urllib.request.urlopen(base + 'example').read().decode()
mine = post('trial', table, 'text/csv')
settings = {k: v for k, v in mine['settings'].items() if v is not None} | {'trials': 10000}
share = post('simulate', json.dumps(settings))['asStrong'] / 10000
print(f'the example: {share:.1%} cross as strongly')
assert .37 < share < .43
P
