# Sourced by the local experimental artifact builders.
# https://github.com/Mbed-TLS/mbedtls/releases/tag/mbedtls-3.6.8
PAKE_MBEDTLS_VERSION=3.6.8
PAKE_MBEDTLS_SHA256=bc54b818e87f49c0b3281dd85d24adaede0e63b4e822e3fbd49c005a38b9595b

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
