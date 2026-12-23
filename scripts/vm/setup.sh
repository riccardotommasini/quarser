#!/bin/sh
# Run ON the VM, from the project directory (~/qruster-vm): installs an isolated Rust toolchain into ./.toolchain (nothing system-wide).
# The installer is downloaded into its own fresh directory and run from there with explicit paths; version pinned to what the laptop uses.
set -e
HERE="$(cd "$(dirname "$0")/../.." && pwd)"; V="${RUST_VERSION:-1.100.1}"
export RUSTUP_HOME="$HERE/.toolchain/rustup" CARGO_HOME="$HERE/.toolchain/cargo"
D="$(mktemp -d)"
curl -sSf --max-time 120 -o "$D/rustup-init" https://static.rust-lang.org/rustup/dist/x86_64-unknown-linux-gnu/rustup-init
chmod +x "$D/rustup-init"
"$D/rustup-init" -y --no-modify-path --profile minimal --default-toolchain "$V"
rm -rf "$D"
"$CARGO_HOME/bin/rustc" --version
