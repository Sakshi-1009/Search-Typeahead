"""
process_dataset.py

Converts the raw AOL search query log (user-ct-test-collection-02.txt)
into a clean, aggregated dataset suitable for loading into Postgres.

Raw format (tab-separated):
    AnonID  Query   QueryTime   ItemRank   ClickURL

Output format (CSV):
    query, total_count, recent_count, last_searched_at

- total_count: number of times this exact query string appears in the
  sampled rows (all-time popularity).
- recent_count: number of occurrences within the last 7 days of the
  dataset's own time range (used to simulate "recent activity" for the
  trending feature, since the data itself is from 2006).
- last_searched_at: timestamp of the most recent occurrence.

We cap the number of raw rows we read (SAMPLE_ROWS) to keep dataset
preparation fast for local dev / demo purposes, while still comfortably
clearing the assignment's 100,000 unique query minimum.
"""

import csv
import sys
from collections import defaultdict
from datetime import datetime, timedelta

RAW_FILE = "../data/user-ct-test-collection-02.txt"
OUTPUT_FILE = "../data/queries_seed.csv"

SAMPLE_ROWS = 300_000          # how many raw log lines to read
MIN_QUERY_LEN = 2
MAX_QUERY_LEN = 200
RECENT_WINDOW_DAYS = 7


def is_junk(query: str) -> bool:
    q = query.strip()
    if not q or q == "-":
        return True
    if len(q) < MIN_QUERY_LEN or len(q) > MAX_QUERY_LEN:
        return True
    return False


def main():
    # sys.maxsize overflows the C long used internally by csv.field_size_limit
    # on 32-bit-long platforms (notably Windows, even on 64-bit Python), so
    # we cap at the largest value that's safe everywhere instead.
    csv.field_size_limit(min(sys.maxsize, 2**31 - 1))

    counts = defaultdict(int)
    last_seen = {}
    timestamps_by_query = defaultdict(list)

    print(f"Reading up to {SAMPLE_ROWS:,} rows from {RAW_FILE} ...")

    with open(RAW_FILE, "r", encoding="utf-8", errors="ignore") as f:
        reader = csv.reader(f, delimiter="\t")
        header = next(reader)  # skip header row
        row_count = 0

        for row in reader:
            if row_count >= SAMPLE_ROWS:
                break
            row_count += 1

            if len(row) < 3:
                continue

            raw_query = row[1].strip().lower()
            raw_time = row[2].strip()

            if is_junk(raw_query):
                continue

            counts[raw_query] += 1

            try:
                ts = datetime.strptime(raw_time, "%Y-%m-%d %H:%M:%S")
                timestamps_by_query[raw_query].append(ts)
                if raw_query not in last_seen or ts > last_seen[raw_query]:
                    last_seen[raw_query] = ts
            except ValueError:
                pass

    print(f"Processed {row_count:,} raw rows -> {len(counts):,} unique queries")

    if not timestamps_by_query:
        print("ERROR: no valid timestamps parsed.")
        return

    # The dataset's own "now" is the max timestamp seen, since this is
    # historical 2006 data. Recency is computed relative to that.
    dataset_now = max(last_seen.values())
    recent_cutoff = dataset_now - timedelta(days=RECENT_WINDOW_DAYS)
    print(f"Dataset 'now' = {dataset_now}, recent window starts {recent_cutoff}")

    rows_written = 0
    with open(OUTPUT_FILE, "w", newline="", encoding="utf-8") as out:
        writer = csv.writer(out)
        writer.writerow(["query", "total_count", "recent_count", "last_searched_at"])

        for query, total_count in counts.items():
            ts_list = timestamps_by_query.get(query, [])
            recent_count = sum(1 for ts in ts_list if ts >= recent_cutoff)
            last_ts = last_seen.get(query, dataset_now)

            writer.writerow([
                query,
                total_count,
                recent_count,
                last_ts.strftime("%Y-%m-%d %H:%M:%S"),
            ])
            rows_written += 1

    print(f"Wrote {rows_written:,} rows to {OUTPUT_FILE}")


if __name__ == "__main__":
    main()
