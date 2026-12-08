#!/bin/sh
# Runs inside diagnosis-service for the emulator overlay: reads the mounted credentials file, trusts the
# emulator CA, then starts the application. Prints no values.
set -eu
cred=/emulator/keys

value() {
  sed -n "s/^[[:space:]]*$1[[:space:]]*=[[:space:]]*//p" "$cred" | head -n 1 | tr -d '\r'
}

if grep -q '^[[:space:]]*aws_session_token' "$cred"; then
  echo "emulator overlay: session credentials are not supported by the archive's SigV4 signer" >&2
  exit 1
fi
LOG_ARCHIVE_ACCESS_KEY="$(value aws_access_key_id)"
LOG_ARCHIVE_SECRET_KEY="$(value aws_secret_access_key)"
if [ -z "$LOG_ARCHIVE_ACCESS_KEY" ] || [ -z "$LOG_ARCHIVE_SECRET_KEY" ]; then
  echo "emulator overlay: no key pair found in the mounted credentials file" >&2
  exit 1
fi
export LOG_ARCHIVE_ACCESS_KEY LOG_ARCHIVE_SECRET_KEY

# The root file system is read-only; /tmp is a tmpfs. "changeit" is the JDK's public default store password.
store=/tmp/truststore
rm -f "$store"
cp "$JAVA_HOME/lib/security/cacerts" "$store"
chmod 600 "$store"
keytool -importcert -noprompt -alias emulator -file /emulator/ca.pem -keystore "$store" -storepass changeit >/dev/null
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} -Djavax.net.ssl.trustStore=$store -Djavax.net.ssl.trustStorePassword=changeit"

exec java -jar /app/app.jar
