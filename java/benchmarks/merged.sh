#!/bin/sh
# Merged-range benchmark: the read benchmark's ten columns with inline strings, the first two cells
# of every tenth row merged, so the ranges follow the cell data. Usage: ./merged.sh [rows] [directory]
#
# "readtime" runs report the mean and best of 5 runs after 2 warm-ups plus the bytes the reading
# thread allocated per run; "read" runs are a single cold read in a fresh JVM for the process's
# peak resident memory. Readers that read the same things must print the same checksum.
set -eu
cd "$(dirname "$0")"
ROWS="${1:-1000000}"
DIR="${2:-target/read-data}"
JAR=target/benchmarks.jar
READERS="HYPAXEL HYPAXEL_MERGED HYPAXEL_ROWS_AND_MERGED FASTEXCEL FASTEXCEL_ROWS_AND_MERGED INFLATE_ONLY"
FILE="$DIR/merged-$ROWS.xlsx"

if [ "$(uname)" = "Darwin" ]; then
  TIME_FLAG=-l
else
  TIME_FLAG=-v
fi

mkdir -p "$DIR"
if [ ! -f "$FILE" ]; then
  java -jar "$JAR" generate "$FILE" "$ROWS" inline merged
fi

for reader in $READERS; do
  java -jar "$JAR" readtime "$reader" "$FILE"
done

for reader in $READERS; do
  /usr/bin/time "$TIME_FLAG" java -jar "$JAR" read "$reader" "$FILE" 2>&1 | grep -E "file=|maximum resident|Maximum resident"
done
