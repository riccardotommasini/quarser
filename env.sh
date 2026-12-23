# source this: isolated Rust toolchain (does not touch Homebrew's rust)
export RUSTUP_HOME="$(cd "$(dirname "${BASH_SOURCE[0]:-$0}")" && pwd)/.toolchain/rustup"
export CARGO_HOME="$(cd "$(dirname "${BASH_SOURCE[0]:-$0}")" && pwd)/.toolchain/cargo"
export PATH="$CARGO_HOME/bin:$PATH"
