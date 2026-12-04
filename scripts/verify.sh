#!/usr/bin/env bash
# Runs the local checks of every implementation a branch changes, with the same path filters
# as the CI workflows. Used by the software factory (`verify` in .factory/config.json).
#
# Usage: scripts/verify.sh [--plan] [base]     (base defaults to origin/main)
#   --plan  print the implementations that would be checked, and run nothing
set -euo pipefail

plan=false
if [[ "${1:-}" == "--plan" ]]; then
  plan=true
  shift
fi
base="${1:-origin/main}"
root="$(git rev-parse --show-toplevel)"
cd "$root"

changed="$(git diff --name-only "$(git merge-base "$base" HEAD)" HEAD)"

affects() {
  local pattern
  for pattern in "$@"; do
    if grep -Eq "$pattern" <<<"$changed"; then
      return 0
    fi
  done
  return 1
}

targets=()
affects '^rust/' '^testdata/' '^\.github/workflows/rust\.yml$' && targets+=(rust)
affects '^python/' '^rust/hypaxel/' '^testdata/' '^\.github/workflows/python\.yml$' && targets+=(python)
affects '^node/' '^rust/hypaxel/' '^testdata/' '^\.github/workflows/node\.yml$' && targets+=(node)
affects '^dotnet/' '^testdata/' '^\.github/workflows/dotnet\.yml$' && targets+=(dotnet)
affects '^go/' '^testdata/' '^\.github/workflows/go\.yml$' && targets+=(go)
affects '^java/' '^testdata/' '^\.github/workflows/java\.yml$' && targets+=(java)
affects '^php/' '^\.github/workflows/php\.yml$' && targets+=(php)

if $plan; then
  echo "benchmarks ${targets[*]:-}"
  exit 0
fi

# Non-interactive shells often lack the rustup toolchain and cargo-installed tools on PATH.
if command -v rustup >/dev/null 2>&1; then
  PATH="$(dirname "$(rustup which cargo)"):$PATH"
fi
PATH="$HOME/.cargo/bin:$PATH"
export PATH

step() {
  printf '\n==> %s\n' "$*"
}

run_rust() (
  cd rust
  export RUSTFLAGS="-D warnings"
  cargo fmt --all --check
  cargo clippy --workspace --all-features --all-targets
  cargo test --workspace --all-features
  cargo test -p hypaxel --no-default-features
  cargo build -p hypaxel --no-default-features --features tokio
)

run_python() (
  cd python
  if [[ ! -x .venv/bin/python ]]; then
    uv venv
  fi
  uv pip install --python .venv/bin/python maturin pytest pytest-asyncio pandas polars numpy openpyxl xlsxwriter fastapi httpx pydantic
  .venv/bin/maturin develop --release
  .venv/bin/python -m pytest
)

run_node() (
  cd node
  npm ci
  npm run build
  npm test
  npm run test:types
  npm run test:browser
  export RUSTFLAGS="-D warnings"
  cargo fmt --all --check
  cargo clippy --workspace --all-targets
  cargo clippy -p hypaxel-wasm --target wasm32-unknown-unknown
)

run_dotnet() (
  cd dotnet
  dotnet format --verify-no-changes
  dotnet build -c Release
  dotnet test -c Release
)

run_go() (
  cd go
  unformatted="$(gofmt -l .)"
  if [[ -n "$unformatted" ]]; then
    echo "gofmt: $unformatted"
    exit 1
  fi
  go vet ./...
  go test -race -cover ./...
  cd tests
  go vet ./...
  go test ./...
)

run_java() (
  cd java
  ./mvnw -B verify
)

run_php() (
  cd php
  composer validate --strict
  composer install --no-interaction
  composer cs
  composer analyse
  if php -m | grep -Eqi '^(pcov|xdebug)$'; then
    composer test:coverage
    php tests/check-coverage.php build/clover.xml 80
  else
    composer test
    echo "warning: no pcov or xdebug, so the 80% coverage gate was not checked (CI checks it)" >&2
  fi
)

step "benchmark results"
python3 scripts/check_benchmarks.py

for target in ${targets[@]+"${targets[@]}"}; do
  step "$target"
  "run_$target"
done

step "passed: benchmarks ${targets[*]:-}"
