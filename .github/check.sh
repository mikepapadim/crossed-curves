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
# run.sh may start the app twice: once to record the AOT cache, then with it. The recording one answers too, and on a
# slow machine it answers for several seconds, so waiting for a steady answer is not enough: wait for the one that
# carries the cache. Only a run told to skip the cache (--plain) is allowed to answer without it.
want='"aotCache":true'
case " $* " in *' --plain '*) want='"ready":true' ;; esac
for _ in $(seq 600); do
    status=$(curl -s "http://127.0.0.1:$PORT/api/status" || true)
    case "$status" in *"$want"*'"ready":true'* | *'"ready":true'*"$want"*) break ;; esac
    case "$status" in *'"problem":""'* | '' | *'"ready":true'*) ;; *) break ;; esac
    kill -0 $pid 2>/dev/null || break
    sleep 1
done
echo "$status"
case "$status" in *'"ready":true'*"$device"* | *"$device"*'"ready":true'*) ;; *) echo "expected $device"; exit 1 ;; esac
python3 - "$PORT" <<'P'
import json, sys, time, urllib.error, urllib.request
base = f'http://127.0.0.1:{sys.argv[1]}/api/'
def open_it(request):
    end = time.time() + 120  # the app may be starting again with the AOT cache
    while True:
        try:
            return urllib.request.urlopen(request, timeout=600)
        except urllib.error.URLError:
            if time.time() > end:
                raise
            time.sleep(1)
def post(path, body, kind='application/json'):
    return json.load(open_it(urllib.request.Request(base + path, body.encode(), {'Content-Type': kind})))
# 10,000 trials with seed 1; devices differ by rounding in a few of them
for smoother, patients, low, high in (('muhaz', 300, .395, .420), ('muhaz', 1000, .408, .438), ('bshazard', 300, .289, .316), ('bshazard', 1000, .238, .267)):
    for again in range(2):
        r = post('simulate', json.dumps({'patients': patients, 'smoother': smoother, 'trials': 10000}))
    print(f"{smoother}, {patients} per arm: {r['crossed']} of 10,000 cross, {10000 / r['seconds']:,.0f} trials a second on the {r['device']}")
    assert low < r['rate'] < high
# changing one assumption at a time: crossing must fall as the true benefit grows, and the tests must find it more often
swept = post('sweep?over=hazardRatio&values=1,0.8,0.6&tests=true', json.dumps({'patients': 300, 'trials': 2000}))
print('hazard ratio ' + ', '.join(f"{p['value']:g}: {p['rate']:.0%} cross, log-rank {p['logRank']:.0%}" for p in swept['points']))
rates = [p['rate'] for p in swept['points']]
found = [p['logRank'] for p in swept['points']]
assert rates == sorted(rates, reverse=True), rates
assert found == sorted(found), found
assert all(p['low'] <= p['rate'] <= p['high'] for p in swept['points'])
assert rates[0] > .9 and found[0] < .1  # no benefit: nearly all cross, the test rightly finds almost nothing

# a sweep that cannot be run says why
for query, wanted in (('sweep?over=hazardRatio&values=abc', 'not a number'), ('sweep?over=nonsense&values=0.8', 'Sweep over'), ('sweep?over=hazardRatio', 'Give values')):
    try:
        post(query, json.dumps({'patients': 300, 'trials': 500}))
        raise SystemExit(f'{query} was accepted')
    except urllib.error.HTTPError as trouble:
        why = json.load(trouble)['problem']
        assert wanted in why, (query, why)
print('a sweep that cannot be run says why')

table = open_it(base + 'example').read().decode()
mine = post('trial', table, 'text/csv')
settings = {k: v for k, v in mine['settings'].items() if v is not None} | {'trials': 10000}
share = post('simulate', json.dumps(settings))['asStrong'] / 10000
print(f'the example: {share:.1%} cross as strongly')
assert .37 < share < .43
P
