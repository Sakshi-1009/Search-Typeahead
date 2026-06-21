"""
benchmark.py

Drives the running typeahead backend (docker compose up first) to produce
the latency / cache-hit-rate / write-reduction numbers referenced in
PERFORMANCE.md.

Usage:
    python3 benchmark.py

Requires: pip install requests
"""

import random
import statistics
import string
import time

import requests

BASE_URL = "http://localhost:8080"

# A realistic mix of prefixes - some very common (1-2 chars, high reuse),
# some narrower, pulled loosely from the kinds of terms in the AOL dataset.
COMMON_PREFIXES = ["g", "y", "m", "e", "go", "ya", "my", "fr", "we", "ca"]
NARROWER_PREFIXES = ["goog", "yaho", "myspa", "ebay", "mapq", "weath", "pogo"]


def time_request(url, params=None, method="GET", json_body=None):
    start = time.perf_counter()
    if method == "GET":
        resp = requests.get(url, params=params, timeout=10)
    else:
        resp = requests.post(url, json=json_body, timeout=10)
    elapsed_ms = (time.perf_counter() - start) * 1000
    resp.raise_for_status()
    return elapsed_ms, resp.json()


def percentile(data, pct):
    data_sorted = sorted(data)
    k = (len(data_sorted) - 1) * (pct / 100)
    f = int(k)
    c = min(f + 1, len(data_sorted) - 1)
    if f == c:
        return data_sorted[f]
    return data_sorted[f] + (data_sorted[c] - data_sorted[f]) * (k - f)


def benchmark_suggestions(num_requests=500):
    print(f"\n=== /suggest latency benchmark ({num_requests} requests) ===")
    latencies = []
    prefixes = COMMON_PREFIXES + NARROWER_PREFIXES

    # Warm-up pass (populates cache so steady-state reflects hits)
    for p in prefixes:
        time_request(f"{BASE_URL}/suggest", params={"q": p})

    for _ in range(num_requests):
        prefix = random.choice(prefixes)
        elapsed_ms, _ = time_request(f"{BASE_URL}/suggest", params={"q": prefix})
        latencies.append(elapsed_ms)

    print(f"  count:  {len(latencies)}")
    print(f"  mean:   {statistics.mean(latencies):.2f} ms")
    print(f"  median: {statistics.median(latencies):.2f} ms")
    print(f"  p95:    {percentile(latencies, 95):.2f} ms")
    print(f"  p99:    {percentile(latencies, 99):.2f} ms")
    print(f"  max:    {max(latencies):.2f} ms")
    return latencies


def benchmark_cold_vs_warm():
    print("\n=== Cold (cache miss) vs warm (cache hit) comparison ===")
    random_prefix = "zz" + "".join(random.choices(string.ascii_lowercase, k=4))

    cold_ms, _ = time_request(f"{BASE_URL}/suggest", params={"q": random_prefix})
    warm_ms, _ = time_request(f"{BASE_URL}/suggest", params={"q": random_prefix[:3]})
    warm_ms2, _ = time_request(f"{BASE_URL}/suggest", params={"q": random_prefix[:3]})

    print(f"  cold (first lookup, DB hit):        {cold_ms:.2f} ms")
    print(f"  warm prefix, 1st call (DB hit):     {warm_ms:.2f} ms")
    print(f"  warm prefix, 2nd call (cache hit):  {warm_ms2:.2f} ms")


def benchmark_cache_hit_rate():
    print("\n=== Cache hit rate (server-reported, /stats/cache) ===")
    _, stats = time_request(f"{BASE_URL}/stats/cache")
    print(f"  hits:     {stats['hits']}")
    print(f"  misses:   {stats['misses']}")
    print(f"  hit rate: {stats['hitRate'] * 100:.1f}%")


def benchmark_batch_writes(num_searches=2000):
    print(f"\n=== Batch write reduction ({num_searches} search submissions) ===")
    _, before = time_request(f"{BASE_URL}/stats/batch")

    # Simulate a realistic search pattern: a small set of popular queries
    # gets searched repeatedly, mixed with some unique ones - this is what
    # makes aggregation effective.
    popular_queries = ["google", "yahoo", "ebay", "myspace", "weather", "mapquest"]
    for i in range(num_searches):
        if random.random() < 0.7:
            query = random.choice(popular_queries)
        else:
            query = f"unique query {i}"
        time_request(f"{BASE_URL}/search", method="POST", json_body={"query": query})

    print("  waiting for scheduled flush (6s)...")
    time.sleep(6)

    _, after = time_request(f"{BASE_URL}/stats/batch")

    searches_delta = after["totalSearchesReceived"] - before["totalSearchesReceived"]
    writes_delta = after["totalDbWritesIssued"] - before["totalDbWritesIssued"]
    reduction_pct = (1 - writes_delta / searches_delta) * 100 if searches_delta else 0

    print(f"  searches submitted:      {searches_delta}")
    print(f"  actual DB writes issued: {writes_delta}")
    print(f"  write reduction:         {reduction_pct:.1f}%")


if __name__ == "__main__":
    print("Typeahead system benchmark")
    print("Make sure `docker compose up` is running first.\n")

    benchmark_suggestions(num_requests=500)
    benchmark_cold_vs_warm()
    benchmark_cache_hit_rate()
    benchmark_batch_writes(num_searches=2000)

    print("\nDone. Paste these numbers into PERFORMANCE.md.")
