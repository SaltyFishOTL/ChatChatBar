#!/usr/bin/env bash
# Robolectric's SDKs are resolved at test runtime, outside ordinary Gradle caching.
# Verify the exact framework JARs before any unit tests begin; use only Maven Central.
# Versions follow Robolectric 4.14.1 DefaultSdkProvider (preinstrumented version 7).
# https://github.com/robolectric/robolectric/blob/robolectric-4.14.1/robolectric/src/main/java/org/robolectric/plugins/DefaultSdkProvider.java
# Update these pinned coordinates/checksums together when upgrading Robolectric
# or introducing tests for an additional SDK. Offline resolution fails, rather
# than skipping tests, if a required JAR was not prefetched.
set -euo pipefail

destination="${1:?Usage: prefetch-robolectric-sdks.sh <cache-directory>}"
repo_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)"
if ! grep -Fq 'testImplementation("org.robolectric:robolectric:4.14.1")' "$repo_root/app/app/build.gradle.kts"; then
  echo "Robolectric version changed; update the pinned SDK manifest before running CI." >&2
  exit 1
fi

mkdir -p -- "$destination"
temporary=""
trap 'if [[ -n "$temporary" ]]; then rm -f -- "$temporary"; fi' EXIT

# Whitelist Maven Central's two URLs and the documented Google Cloud mirror:
# https://docs.cloud.google.com/docs/buildpacks/java
# Do not follow redirects. Verify every restored/new JAR against its Central pin.
repositories=(
  "https://repo.maven.apache.org/maven2"
  "https://maven-central.storage-download.googleapis.com/maven2"
  "https://repo1.maven.org/maven2"
)

verify() {
  local actual
  actual="$(sha512sum -- "$1")" || return 1
  [[ "${actual%% *}" == "$2" ]]
}

while read -r sdk version expected_sha512; do
  name="android-all-instrumented-${version}.jar"
  path="$destination/$name"
  if [[ -f "$path" ]] && verify "$path" "$expected_sha512"; then
    echo "Robolectric API $sdk: verified cached $name"
    continue
  fi

  rm -f -- "$path"
  temporary="$(mktemp "$destination/.${name}.XXXXXX")"
  downloaded=false
  for repository in "${repositories[@]}"; do
    url="$repository/org/robolectric/android-all-instrumented/$version/$name"
    for integrity_attempt in 1 2; do
      : > "$temporary"
      echo "Robolectric API $sdk: fetching $url (integrity attempt $integrity_attempt)"
      transfer_ok=false
      # Log transport status independently from integrity, including successful
      # HTTP requests that return a redirect, a partial response or corrupt bytes.
      if response="$(curl --fail --silent --show-error --proto '=https' \
          --connect-timeout 15 --max-time 240 --retry 3 --retry-connrefused \
          --retry-max-time 360 --output "$temporary" \
          --write-out '%{http_code} %{size_download}' "$url")"; then
        transfer_ok=true
      else
        curl_status=$?
        echo "Robolectric API $sdk: curl exit $curl_status" >&2
      fi
      actual="$(sha512sum -- "$temporary")"
      actual="${actual%% *}"
      bytes="$(wc -c < "$temporary")"
      echo "Robolectric API $sdk: HTTP/status bytes=$response; persisted bytes=$bytes"
      echo "Robolectric API $sdk: expected SHA-512 $expected_sha512"
      echo "Robolectric API $sdk: actual   SHA-512 $actual"

      if [[ "$transfer_ok" == true && "${response%% *}" == 200 && "$actual" == "$expected_sha512" ]]; then
        mv -f -- "$temporary" "$path"
        temporary=""
        downloaded=true
        echo "Robolectric API $sdk: SHA-512 verified $name"
        break 2
      fi

      if [[ "$transfer_ok" == true && "${response%% *}" == 200 ]]; then
        # A checksum disagreement remains a hard failure. Query this exact
        # artifact's published digest only for diagnosis; never replace the pin.
        published="$(curl --fail --silent --show-error --proto '=https' \
          --max-filesize 4096 --connect-timeout 10 --max-time 20 "$url.sha512" || true)"
        if [[ "$published" =~ ^[[:xdigit:]]{128}$ ]]; then
          echo "Robolectric API $sdk: endpoint published SHA-512 $published"
        fi
        if [[ "$integrity_attempt" == 1 ]]; then
          sleep 4
          continue
        fi
      fi
      break
    done
    echo "Robolectric API $sdk: download or integrity check failed, trying next whitelisted endpoint." >&2
  done
  if [[ "$downloaded" != true ]]; then
    echo "Robolectric API $sdk: could not obtain the verified SDK; no unit tests were skipped." >&2
    exit 1
  fi
done <<'SDK_MANIFEST'
28 9-robolectric-4913185-2-i7 24687b9ea919eb20f5e27e47274f2aa711e98eb332d4769d34044a3b4952a71393831d0a3f61ba726dc8fe220673a76138c11a0716f304999e5b029146fe88eb
34 14-robolectric-10818077-i7 7cdc0b1306e7865f1acd25a363073149654caee5b8e278c5ae37ff4724185724eff39f0b0111800b521e640bb28698d9d2e655134a801569a0f07470e7b5f455
35 15-robolectric-12650502-i7 87bdd0341838f5f630e1ff412ab29cb2f06e0f8cb7751f14679d11b4ee6084873001f8f6a8581ae6e139fa7c9a654b632412827430f984ebecc3c2588674f7e7
SDK_MANIFEST
