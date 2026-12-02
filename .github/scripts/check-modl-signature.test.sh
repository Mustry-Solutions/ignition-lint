#!/usr/bin/env bash
#
# Tests check-modl-signature.sh against modules signed with a made-up CA chain.
# Needs OpenSSL 3, zip, unzip, python3 and Java 11 or later.

set -euo pipefail

script="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/check-modl-signature.sh"
dir=$(mktemp -d)
trap 'rm -rf "$dir"' EXIT
cd "$dir"

quiet() { "$@" >/dev/null 2>&1; }

# A root, an intermediate and a signing certificate for "Test Org BV".
quiet openssl req -x509 -newkey rsa:2048 -nodes -days 2 -subj "/O=Test CA/CN=Test Root" \
  -addext basicConstraints=critical,CA:true -keyout root.key -out root.pem
quiet openssl req -newkey rsa:2048 -nodes -subj "/O=Test CA/CN=Test Intermediate" \
  -keyout inter.key -out inter.csr
quiet openssl x509 -req -in inter.csr -CA root.pem -CAkey root.key -CAcreateserial -days 2 \
  -extfile <(echo basicConstraints=critical,CA:true) -out inter.pem
quiet openssl req -newkey rsa:2048 -nodes -subj "/C=BE/O=Test Org BV/CN=Test Org BV" \
  -keyout signer.key -out signer.csr
quiet openssl x509 -req -in signer.csr -CA inter.pem -CAkey inter.key -CAcreateserial -days 2 \
  -out signer.pem

# The module signer writes signatures.properties with java.util.Properties,
# which escapes spaces, ':', '=', '#', '!' and non-ASCII characters in keys.
cat >Store.java <<'EOF'
import java.util.Properties;

public class Store {
    public static void main(String[] args) throws Exception {
        Properties p = new Properties();
        for (int i = 0; i + 1 < args.length; i += 2) p.setProperty(args[i], args[i + 1]);
        p.store(System.out, null);
    }
}
EOF

files=(module.xml a.jar lib/a.jar "lib/my file.jar" "web/a:b.js" "web/[id].js" "web/#!é.js")

# make_modl <name> <key> <certificate...>: a module with two files of the same
# name in different folders and files with awkward names, signed the way the
# Ignition module signer does it.
make_modl() {
  local name=$1 key=$2 f
  local args=()
  shift 2
  rm -rf "content-$name"
  mkdir -p "content-$name/lib" "content-$name/web"
  for f in "${files[@]}"; do
    echo "$name $f" >"content-$name/$f"
    args+=("/$f" "$(openssl dgst -sha256 -sign "$key" "content-$name/$f" | base64 | tr -d '\n')")
  done
  java Store.java "${args[@]}" >"content-$name/signatures.properties"
  cat "$@" >"chain-$name.pem"
  openssl crl2pkcs7 -nocrl -certfile "chain-$name.pem" -outform DER -out "content-$name/certificates.p7b"
  rm -f "$name.modl"
  (cd "content-$name" && quiet zip -r "../$name.modl" .)
}

failures=0

# expect <name> <pass|fail> <text in the output> <module> [organisation]
expect() {
  local name=$1 want=$2 text=$3 modl=$4 org=${5:-Test Org BV} out got=pass
  out=$("$script" "$modl" "$org" 2>&1) || got=fail
  if [[ $got == "$want" && $out == *"$text"* ]]; then
    echo "ok   $name"
  else
    echo "FAIL $name: expected $want with '$text', got $got:"
    sed 's/^/       /' <<<"$out"
    failures=$((failures + 1))
  fi
}

make_modl good signer.key signer.pem inter.pem root.pem
expect "a correctly signed module passes" pass "7 files signed by" good.modl
expect "the organisation must match" fail "expected organisation 'Other BV'" good.modl "Other BV"
expect "a longer organisation name does not match" fail "expected organisation" good.modl "Org BV"

make_modl tampered signer.key signer.pem inter.pem root.pem
echo "changed" >content-tampered/a.jar
(cd content-tampered && quiet zip ../tampered.modl a.jar)
expect "a changed file fails" fail "a.jar does not verify" tampered.modl

make_modl brackets signer.key signer.pem inter.pem root.pem
echo "changed" >"content-brackets/web/[id].js"
(cd content-brackets && quiet zip ../brackets.modl "web/[id].js")
expect "a changed file with brackets in its name fails" fail "web/[id].js does not verify" brackets.modl

make_modl missing signer.key signer.pem inter.pem root.pem
grep -v -F '/lib/my\ file.jar=' content-missing/signatures.properties >content-missing/kept
mv content-missing/kept content-missing/signatures.properties
(cd content-missing && quiet zip ../missing.modl signatures.properties)
expect "a file without a signature fails" fail "lib/my file.jar has no signature" missing.modl

make_modl wrongkey inter.key signer.pem inter.pem root.pem
expect "a signature by another key fails" fail "does not verify" wrongkey.modl

make_modl selfsigned root.key root.pem inter.pem
expect "a self-signed signer fails" fail "self-signed" selfsigned.modl

make_modl alone signer.key signer.pem
expect "a certificate without its chain fails" fail "holds 1 certificate" alone.modl

make_modl order signer.key signer.pem root.pem inter.pem
expect "a chain out of order fails" fail "is not issued by certificate 2" order.modl

make_modl noroot signer.key signer.pem inter.pem
expect "a chain without its root fails" fail "stops before a root" noroot.modl

mkdir -p unsigned && echo x >unsigned/module.xml && (cd unsigned && quiet zip ../unsigned.modl module.xml)
expect "an unsigned module fails" fail "not signed" unsigned.modl

if ((failures > 0)); then
  echo "$failures test(s) failed"
  exit 1
fi
