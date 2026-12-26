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

## Mobile app

A new Android app (in `mobile/`) is being built next to the web app. It needs Flutter and the Android tools.

### Updating your data

Starting this version updates your database (migrations V8 to V10). Before any such update, `./run.sh start` saves a
copy of the database as `data/backups/before-update-V<old version>-<date>-<time>.sql`, and does not start if the copy
fails. That file is not encrypted and is never deleted automatically; keep it private.

### Try it on this computer

Run these from the StaffBook folder.

1. Start the server, and leave this window open (the "server window"):

       ./run.sh start

2. In a second window, make your mobile number a super admin:

       ./run.sh super-admin <your-mobile>

3. Create two made-up businesses to try the app with. Use three different numbers:

       ./run.sh demo <owner-mobile> <manager-mobile> <staff-mobile>

   These demo businesses are saved in the same database as your real data, and there is no command to remove them yet.
   They are kept separate from your own business.

4. Start an Android emulator, or plug in an Android phone with USB debugging switched on.
5. Let the phone reach the server on this computer (repeat after reconnecting the phone or restarting the emulator):

       adb reverse tcp:8080 tcp:8080

   `adb` comes with the Android tools (on a Mac usually `~/Library/Android/sdk/platform-tools/adb`).

6. Start the app:

       cd mobile
       flutter run

7. In the app, choose the language and enter a mobile number. No SMS is sent: the 6-digit code appears in the server
   window, on a line like `DEV ONLY - OTP for ******0001: 123456`.

The app talks to `http://127.0.0.1:8080` unless told otherwise. To use another address:

    flutter run --dart-define=API_BASE=https://your-server.example

Plain `http` is accepted only in development (debug) builds, and only for this computer (`127.0.0.1`, `localhost`,
`10.0.2.2`). Any other address, and every release build, needs `https`.

### What phase 1 contains

- Login by mobile number with a one-time code.
- One login can belong to several businesses, with a switcher; each business sees only its own data.
- A home screen with its own tabs for super admin, owner, manager and staff. The tabs are still empty.
- Profile and log out, and an offline screen with "Try again".
- English only.

Not in yet: your existing web business does not show in the phone app, because a web login has no mobile number and
there is no screen or command to add one. The app still has the standard Flutter icon.

Screenshots, taken on an emulator with made-up numbers:

- [Language](docs/screenshots/phase-1/01-language.png)
- [Mobile number](docs/screenshots/phase-1/02-mobile-number.png)
- [Code](docs/screenshots/phase-1/03-otp.png)
- [Wrong code](docs/screenshots/phase-1/04-otp-wrong-code.png)
- [Choose business](docs/screenshots/phase-1/05-switcher.png)
- [Owner home](docs/screenshots/phase-1/06-owner-home.png)
- [Owner attendance tab](docs/screenshots/phase-1/07-owner-attendance-tab.png)
- [Super admin home](docs/screenshots/phase-1/08-super-admin-home.png)
- [Profile](docs/screenshots/phase-1/09-profile.png)
- [Log out question](docs/screenshots/phase-1/10-logout-confirm.png)
- [Manager home](docs/screenshots/phase-1/11-manager-home.png)
- [Staff home](docs/screenshots/phase-1/12-staff-home.png)
- [Offline](docs/screenshots/phase-1/13-offline.png)
- [Large text](docs/screenshots/phase-1/14-owner-home-large-text.png)

## Notes

- MySQL runs on port 33307 and Redis on 63800, both only on this computer. Data and generated passwords are in `data/`.
- To run against a copy of your database, set `DB_NAME` to its name and `REDIS_DB` to a number from 1 to 15. The copy
  must already exist. It uses its own `data/backups-<name>/` and `data/selfies-<name>/`, and makes no off-site copy.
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

The phone app's login is not ready for a public server until phase 7: there is no SMS provider yet, so login codes
cannot be sent.

The app listens on this computer only. To use it from phones, put it on a server behind a reverse proxy that
provides HTTPS (for example Caddy or nginx with a certificate), forwarding to port 8080, and start it with:

    SECURE=true FORWARD_HEADERS=native ./run.sh start

`SECURE=true` sends the login cookie over HTTPS only. Create the owner on the server with `./run.sh owner-password <username>`.
Phones need HTTPS for the camera and location to work. This setup has not been tried on a real server yet.
