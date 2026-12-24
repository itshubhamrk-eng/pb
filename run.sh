#!/bin/sh
# Runs StaffBook with its own private MySQL and Redis. Usage: ./run.sh [start|test|stop]
set -eu
cd "$(dirname "$0")"
ROOT=$(pwd); DATA="$ROOT/data"
MYSQL_HOME=${MYSQL_HOME:-/opt/homebrew/opt/mysql@8.4}
DB_PORT=${DB_PORT:-33307}; REDIS_PORT=${REDIS_PORT:-63800}
SOCK="${TMPDIR:-/tmp}/staffbook-mysql.sock"
mkdir -p "$DATA/redis"; chmod 700 "$DATA"

# Passwords are generated once and kept only on this computer.
if [ ! -f "$DATA/env" ]; then
  (umask 077; printf 'DB_PASSWORD=%s\nDB_ROOT_PASSWORD=%s\nREDIS_PASSWORD=%s\n' \
    "$(openssl rand -hex 16)" "$(openssl rand -hex 16)" "$(openssl rand -hex 16)" > "$DATA/env")
fi
grep -q BACKUP_PASSPHRASE "$DATA/env" || printf 'BACKUP_PASSPHRASE=%s\n' "$(openssl rand -hex 24)" >> "$DATA/env"
for name in OTP_SECRET JWT_SECRET; do
  grep -q "^$name=" "$DATA/env" || printf '%s=%s\n' "$name" "$(openssl rand -base64 32)" >> "$DATA/env"
done
. "$DATA/env"
export DB_PASSWORD REDIS_PASSWORD DB_PORT REDIS_PORT BACKUP_PASSPHRASE OTP_SECRET JWT_SECRET
export OFFSITE_DIR="${OFFSITE_DIR:-}" SELFIE_DIR="$DATA/selfies"
export BACKUP_DIR="$DATA/backups" MYSQLDUMP="$MYSQL_HOME/bin/mysqldump"

# A wrong number of mobiles is said at once, before anything is started or built.
usage() {
  echo "Usage: ./run.sh $1"
  echo "Put quotes around a number typed with spaces, for example: ./run.sh super-admin \"+91 90000 00001\""
  exit 1
}
case "${1:-}" in
  super-admin) [ $# -eq 2 ] || usage "super-admin <mobile>" ;;
  demo) [ $# -eq 4 ] || usage "demo <owner-mobile> <manager-mobile> <staff-mobile>" ;;
esac

running() { [ -f "$1" ] && kill -0 "$(cat "$1")" 2>/dev/null; }

services() {
  if [ ! -d "$DATA/mysql/mysql" ]; then
    "$MYSQL_HOME/bin/mysqld" --no-defaults --initialize-insecure --datadir="$DATA/mysql" 2>"$DATA/mysql-init.log"
  fi
  if ! running "$DATA/mysql.pid"; then
    nohup "$MYSQL_HOME/bin/mysqld" --no-defaults --datadir="$DATA/mysql" --port="$DB_PORT" --bind-address=127.0.0.1 \
      --socket="$SOCK" --mysqlx=OFF --pid-file="$DATA/mysql.pid" >"$DATA/mysql.log" 2>&1 &
  fi
  i=0; until running "$DATA/mysql.pid" && [ -S "$SOCK" ]; do i=$((i+1)); [ $i -lt 60 ] || { echo "MySQL did not start, see data/mysql.log"; exit 1; }; sleep 1; done
  if [ ! -f "$DATA/db-ready" ]; then
    "$MYSQL_HOME/bin/mysql" --no-defaults --socket="$SOCK" -uroot <<SQL
CREATE DATABASE staffbook; CREATE DATABASE staffbook_test;
CREATE USER 'staffbook'@'127.0.0.1' IDENTIFIED BY '$DB_PASSWORD';
CREATE USER 'staffbook'@'localhost' IDENTIFIED BY '$DB_PASSWORD';
GRANT ALL ON staffbook.* TO 'staffbook'@'127.0.0.1'; GRANT ALL ON staffbook_test.* TO 'staffbook'@'127.0.0.1';
GRANT ALL ON staffbook.* TO 'staffbook'@'localhost'; GRANT ALL ON staffbook_test.* TO 'staffbook'@'localhost';
ALTER USER 'root'@'localhost' IDENTIFIED BY '$DB_ROOT_PASSWORD';
SQL
    touch "$DATA/db-ready"
  fi
  if ! running "$DATA/redis.pid"; then
    # The config is piped in so the password does not show up in the process list.
    printf 'bind 127.0.0.1\nport %s\nrequirepass %s\ndir "%s"\nappendonly yes\ndaemonize yes\npidfile "%s"\n' \
      "$REDIS_PORT" "$REDIS_PASSWORD" "$DATA/redis" "$DATA/redis.pid" | redis-server -
  fi
}

build() {
  (cd frontend && [ -d node_modules ] || npm install)
  (cd frontend && npx ng build)
  rm -rf backend/src/main/resources/static
  cp -R frontend/dist/frontend/browser backend/src/main/resources/static
}

# The build gives the jar a fixed old date, so it is touched afterwards: its date then says when it was made.
package() { (cd backend && mvn -q -DskipTests clean package && touch target/staffbook.jar); }
stale() {
  [ ! -f backend/target/staffbook.jar ] ||
    [ -n "$(find backend/src/main backend/pom.xml -type f ! -name .DS_Store -newer backend/target/staffbook.jar)" ]
}

case "${1:-start}" in
  start) services; build; package; cd backend; exec java -jar target/staffbook.jar ;;
  test) services; cd backend; mvn -q test ;;
  super-admin|demo)
    services
    if stale; then
      # Replacing the jar under a running app can break that app.
      if lsof -t backend/target/staffbook.jar >/dev/null 2>&1; then
        echo "StaffBook has changed since it was started. Stop the app with Ctrl+C, then run this again."; exit 1
      fi
      echo "Building StaffBook first. This can take a few minutes."
      [ -f backend/src/main/resources/static/index.html ] || build
      package
    fi
    [ "$1" = demo ] && MAIN=com.staffbook.identity.DemoCommand || MAIN=com.staffbook.identity.SuperAdminCommand
    cd backend; shift; exec java -cp target/staffbook.jar -Dloader.main=$MAIN org.springframework.boot.loader.launch.PropertiesLauncher "$@" ;;
  owner-password|decrypt-backup)
    services; [ -f backend/target/staffbook.jar ] || package
    cd backend
    [ "$1" = owner-password ] && MAIN=com.staffbook.identity.OwnerPassword || MAIN=com.staffbook.admin.DecryptBackup
    shift; exec java -cp target/staffbook.jar -Dloader.main=$MAIN org.springframework.boot.loader.launch.PropertiesLauncher "$@" ;;
  stop) for f in "$DATA/redis.pid" "$DATA/mysql.pid"; do running "$f" && kill "$(cat "$f")" || true; done ;;
  *) echo "Usage: ./run.sh [start|test|stop|owner-password [username]|decrypt-backup <file.enc> <out.sql>|super-admin <mobile>|demo <owner-mobile> <manager-mobile> <staff-mobile>]"; exit 1 ;;
esac
