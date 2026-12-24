# StaffBook

Staff attendance and payroll: Angular frontend, Java (Spring Boot) backend, MySQL database, Redis.

Needs Java 21, Maven, Node, MySQL 8.4 and Redis (`MYSQL_HOME` if MySQL is not the Homebrew 8.4 install).

    ./run.sh start   # http://localhost:8080
    ./run.sh test    # backend tests, uses the separate staffbook_test database
    ./run.sh stop    # stops the private MySQL and Redis (stop the app with Ctrl+C first)
    ./run.sh owner-password [username]            # set the owner's password (or create the owner) on this computer
    ./run.sh decrypt-backup <file.enc> <out.sql>  # open an off-site backup
    ./run.sh super-admin <mobile>                 # make this mobile number a super admin (creates the person if new)
    ./run.sh demo <owner-mobile> <manager-mobile> <staff-mobile>  # two demo businesses, development only

In development, login codes (OTP) are not sent by SMS; they appear in the server log.

## Features

- Employees: details, shift, login, mark as left (history kept).
- Work time: shifts, weekly off, holidays, check-in and check-out, hours, late and half day, corrections with a reason.
- Salary: monthly, daily and hourly pay, overtime, late fine, advances. Monthly pay is limited to days employed in the month someone joins or leaves.
- Salary changes from a chosen month, with history. Bonus and deduction entries with a reason. A month is draft, then finalised (can be reopened), then paid (locked). Payslip PDFs once finalised.
- Passwords: everyone can change their own; changing one ends that person's other sessions.
- Check-in selfies are saved in `data/selfies/` and deleted after the number of days in Settings (default 90).
  Staff agree once to selfie, location and time being saved before their first check-in.
- Staff screens in English or Hindi.
- Branches, each with its own check-in location. A staff login can be made manager: it approves check-ins and leave
  and edits attendance for the others in the same branch, and cannot open salaries, staff records or settings.
- Leave: staff ask, the owner or their manager decides, approved working days become paid leave. Alerts in the app
  tell staff about decisions and paid salaries. There is no SMS, WhatsApp or push message.
- PF, ESI and professional tax: rates and limits in Settings, switched on per person. Payslips show them, and
  Reports has a PF, ESI and tax CSV and a bank payout CSV. The app sends no money and files nothing with the
  government. Income tax (TDS) is not calculated.
- History of changes, under Settings.
- Times follow `APP_ZONE` (default `Asia/Kolkata`).

## Notes

- MySQL runs on port 33307 and Redis on 63800, both only on this computer. Data and generated passwords are in `data/`.
- `old-node/` is the earlier Node version, no longer used.

## Backups

Backups are made on the computer that runs the app. The web app has no backup download or restore.

- While the app runs, it dumps the whole database to `data/backups/` every hour: hourly files (last 48 kept) and
  daily files (last 30 kept). Selfies are not in these dumps.
- Off-site copy: start with `OFFSITE_DIR=/path/to/another/drive ./run.sh start`. The day's dump is copied there as
  `day-<date>.sql.enc` (last 30 kept), encrypted with `BACKUP_PASSPHRASE` from `data/env`. Keep a copy of that
  passphrase somewhere else: without it the copies cannot be opened.
- To open an off-site copy: `./run.sh decrypt-backup <file.enc> <out.sql>`. Give full paths (the command runs inside
  `backend/`).
- On a new computer, do this before decrypting: run `./run.sh stop` once, which creates `data/env` with new passwords.
  Then replace its `BACKUP_PASSPHRASE` line with your saved one. Do not create `data/env` by hand: the other passwords
  would be missing.
- To restore a dump, stop the app and keep MySQL running (`decrypt-backup` leaves it running). Then run this and, when
  asked, enter the `DB_PASSWORD` from `data/env`:

      "${MYSQL_HOME:-/opt/homebrew/opt/mysql@8.4}/bin/mysql" --no-defaults -h 127.0.0.1 -P 33307 -u staffbook -p staffbook < <out.sql>

## Going live

The app listens on this computer only. To use it from phones, put it on a server behind a reverse proxy that
provides HTTPS (for example Caddy or nginx with a certificate), forwarding to port 8080, and start it with:

    SECURE=true FORWARD_HEADERS=native ./run.sh start

`SECURE=true` sends the login cookie over HTTPS only. Create the owner on the server with `./run.sh owner-password <username>`.
Phones need HTTPS for the camera and location to work. This setup has not been tried on a real server yet.
