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
# Needs openssl, unzip and python3.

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

# Every other file must carry a signature that verifies with the signer's key,
# under the key "/<entry name>" as Ignition looks it up. Python reads the zip by
# exact entry name and the properties file with java.util.Properties' escapes,
# which unzip and a plain text search get wrong for names such as
# "lib/my file.jar", "web/a:b.js" or "web/[id].js".
openssl x509 -in "$signer" -noout -pubkey >"$work/signer.pub"
result=$(python3 -I - "$modl" "$work" 2>"$work/python.err" <<'PY'
import base64, os, re, subprocess, sys, zipfile

modl, work = sys.argv[1], sys.argv[2]

def unescape(text):
    escapes = {"t": "\t", "n": "\n", "r": "\r", "f": "\f"}
    def one(m):
        s = m.group(1)
        if s.startswith("u"):
            return chr(int(s[1:], 16))
        return escapes.get(s, s)
    return re.sub(r"\\(u[0-9a-fA-F]{4}|.)", one, text)

def properties(text):
    # Enough of java.util.Properties for what Properties.store writes: one
    # entry per line, the key ends at the first unescaped '=' or ':'.
    entries = {}
    for line in text.splitlines():
        line = line.lstrip()
        if not line or line[0] in "#!":
            continue
        m = re.match(r"((?:\\.|[^\\=:])*)\s*[=:]\s*(.*)", line)
        if m:
            entries[unescape(m.group(1).rstrip())] = unescape(m.group(2))
    return entries

with zipfile.ZipFile(modl) as z:
    signatures = properties(z.read("signatures.properties").decode("latin-1"))
    signed = 0
    for info in z.infolist():
        name = info.filename
        # Python reads a name without the zip's UTF-8 flag as code page 437.
        # Java, and so Ignition, reads every name as UTF-8.
        if not info.flag_bits & 0x800:
            name = name.encode("cp437").decode("utf-8", "replace")
        if info.is_dir() or name in ("certificates.p7b", "signatures.properties"):
            continue
        if "/" + name not in signatures:
            sys.exit(f"{name} has no signature")
        try:
            signature = base64.b64decode(signatures["/" + name], validate=True)
        except ValueError:
            sys.exit(f"the signature of {name} is not base64")
        with open(os.path.join(work, "signature"), "wb") as f:
            f.write(signature)
        with open(os.path.join(work, "content"), "wb") as f:
            f.write(z.read(info))
        check = subprocess.run(
            ["openssl", "dgst", "-sha256", "-verify", os.path.join(work, "signer.pub"),
             "-signature", os.path.join(work, "signature"), os.path.join(work, "content")],
            capture_output=True)
        if check.returncode != 0:
            sys.exit(f"the signature of {name} does not verify with the signing certificate")
        signed += 1
    if signed == 0:
        sys.exit("holds no files to sign")
    print(signed)
PY
) || fail "$(tail -n 1 "$work/python.err")"

echo "$modl: $result files signed by $subject, issued by $issuer"
