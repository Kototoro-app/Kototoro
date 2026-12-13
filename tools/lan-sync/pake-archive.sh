# Sourced by the local experimental artifact builders.
# https://github.com/Mbed-TLS/mbedtls/releases/tag/mbedtls-4.1.2
PAKE_MBEDTLS_VERSION=4.1.2
PAKE_MBEDTLS_SHA256=392215e5e4846df04e2f4c4516079303bd73edde837d8f3e68fb4d4d7ddf0126

verify_pake_archive() {
  local actual
  if command -v sha256sum >/dev/null; then
    actual="$(sha256sum < "$1" | awk '{print $1}')"
  else
    actual="$(shasum -a 256 < "$1" | awk '{print $1}')"
  fi
  if [[ "$actual" != "$PAKE_MBEDTLS_SHA256" ]]; then
    echo "Mbed TLS archive checksum mismatch" >&2
    return 1
  fi
}
