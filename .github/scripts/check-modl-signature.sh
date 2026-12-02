#!/usr/bin/env bash
#
# check-modl-signature.sh <module.modl> <organisation>
#
# Proves that a signed module carries a CA-issued certificate chain for the
# given organisation and that every file in it is signed by that certificate.
# Ignition reads the first certificate in certificates.p7b as the signer, so
# that is the one checked. A self-signed certificate fails: releases are signed
# through DigiCert KeyLocker, and a self-signed one means the wrong key was used.
#
# Needs openssl, unzip and base64.

set -euo pipefail

if (($# != 2)); then
  echo "usage: $0 <module.modl> <organisation>" >&2
  exit 2
fi
modl=$1
organisation=$2

fail() {
  echo "::error::$modl: $*" >&2
  exit 1
}

[[ -f $modl ]] || fail "no such file"

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

entries=$(unzip -Z1 "$modl")
grep -qx certificates.p7b <<<"$entries" || fail "has no certificates.p7b, so it is not signed"
grep -qx signatures.properties <<<"$entries" || fail "has no signatures.properties, so it is not signed"

# The chain, split into one file per certificate in the order the module holds them.
unzip -p "$modl" certificates.p7b >"$work/certificates.p7b"
openssl pkcs7 -inform DER -in "$work/certificates.p7b" -print_certs >"$work/chain.pem" 2>/dev/null ||
  fail "certificates.p7b is not a DER PKCS#7 file"
awk -v dir="$work" '
  /-----BEGIN CERTIFICATE-----/ { n++; out = dir "/cert" n ".pem" }
  out { print > out }
  /-----END CERTIFICATE-----/ { close(out); out = "" }
' "$work/chain.pem"
count=$(find "$work" -name 'cert*.pem' | wc -l | tr -d ' ')
((count >= 2)) || fail "certificates.p7b holds $count certificate(s), expected the signing certificate and its CA chain"

field() { openssl x509 -in "$1" -noout "$2" -nameopt RFC2253 | sed 's/^[a-z]*=//'; }

signer=$work/cert1.pem
subject=$(field "$signer" -subject)
issuer=$(field "$signer" -issuer)
[[ $subject != "$issuer" ]] || fail "the signing certificate is self-signed ($subject)"
[[ ,$subject, == *",O=$organisation,"* ]] ||
  fail "the signing certificate belongs to '$subject', expected organisation '$organisation'"

# Each certificate must be issued by the next one, up to a self-signed root.
for ((i = 1; i < count; i++)); do
  [[ $(field "$work/cert$i.pem" -issuer) == "$(field "$work/cert$((i + 1)).pem" -subject)" ]] ||
    fail "certificate $i is not issued by certificate $((i + 1)) in certificates.p7b"
  openssl verify -partial_chain -CAfile "$work/cert$((i + 1)).pem" "$work/cert$i.pem" >/dev/null 2>&1 ||
    fail "the signature on certificate $i does not verify against certificate $((i + 1))"
done
root=$work/cert$count.pem
[[ $(field "$root" -subject) == "$(field "$root" -issuer)" ]] ||
  fail "the chain in certificates.p7b stops before a root certificate"

# Every other file must carry a signature that verifies with the signer's key.
openssl x509 -in "$signer" -noout -pubkey >"$work/signer.pub"
unzip -p "$modl" signatures.properties >"$work/signatures.properties"
signed=0
while IFS= read -r entry; do
  [[ $entry == certificates.p7b || $entry == signatures.properties || $entry == */ ]] && continue
  # java.util.Properties escapes '=' and ':' with a backslash. Base64 and these
  # paths hold no other backslashes, so dropping them all restores the value.
  line=$(awk -v key="/$entry=" 'index($0, key) == 1 { print; exit }' "$work/signatures.properties")
  [[ -n $line ]] || fail "$entry has no signature"
  value=${line#*=}
  printf '%s' "${value//\\/}" | base64 -d >"$work/signature" 2>/dev/null || fail "the signature of $entry is not base64"
  unzip -p "$modl" "$entry" >"$work/content"
  openssl dgst -sha256 -verify "$work/signer.pub" -signature "$work/signature" "$work/content" >/dev/null 2>&1 ||
    fail "the signature of $entry does not verify with the certificate of $subject"
  signed=$((signed + 1))
done <<<"$entries"
((signed > 0)) || fail "holds no files to sign"

echo "$modl: $signed files signed by $subject, issued by $issuer"
