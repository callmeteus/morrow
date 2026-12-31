# TinyASR (vendored)

- Upstream: https://github.com/dkaraush/tinyasr
- Commit: `c2e03f26442ab2e4b9e14c3919a85eede2f86d84` (2026-12-29)
- License: Apache-2.0 (code and models)

Only the Rust library and the C headers are vendored. The model files are
downloaded from the same commit by `packages/ai-model/fetch-model.sh`, which
checks their SHA-256.

Local change: the `readme` key was removed from `Cargo.toml`, because the
upstream README is not vendored.
