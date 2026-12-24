# StaffBook: solution plan

## Current plan: many businesses, with a mobile app (from 24 December 2026)

StaffBook is now being turned into a product for many businesses. This replaces the "your business only" decision in
section 2 below. The rest of this document is the earlier single-business plan, kept for reference.

- Design: `docs/superpowers/specs/2026-12-24-multi-tenant-staffbook-design.md`
- Phase 1 work plan: `docs/superpowers/plans/2026-12-24-phase-1-tenancy-otp-app-shell.md`
- Run steps: the "Mobile app" section of `README.md`

| Phase | Contents | State |
|---|---|---|
| 1. Foundation | Setup, database, OTP login, roles, separation of businesses, app theme and empty home screens | Done; tried on an Android emulator |
| 2. Super admin | Businesses, plans, subscriptions, payments, PIN, audit log; subscription rules enforced by the server | Upcoming |
| 3. Owner | Branches with location, shifts, staff, managers; plan limits | Upcoming |
| 4. Attendance | Attendance, offline sync, leave | Upcoming |
| 5. Salary | Salary, advances, payslips; PF, ESI and payout files as options | Upcoming |
| 6. Extras | Reports, notifications, shop phone mode, Hindi and Marathi | Upcoming |
| 7. Release | Security review, tests, deployment guide; retiring the web app once the phone app covers it, after your confirmation | Upcoming |

Still open from phase 1: no SMS provider (codes appear in the server window), not tried on a real phone or a real
server, and the existing web business cannot be opened from the phone app yet.

---

## Earlier plan (single business)

Date: 21 December 2026. Status: draft for your approval. Nothing in it is built unless marked "exists".

## 1. Goal

A small business owner can run staff, attendance, work time, salary and advances from a phone, without a paper register, and can prove any salary figure when a staff member disputes it.

**Success measures**
- Owner adds a first employee and marks attendance in under 3 minutes.
- Month-end salary for 25 staff takes under 15 minutes.
- Every payslip line can be traced to attendance, a rule or a manual entry with a name and date.

**Not in scope for now:** accounting, invoicing, hiring, task management.

## 2. Scope decision

**For your business only** (confirmed 21 December 2026). No multi-business support, subscription billing or public sign-up. Branches stay, for more than one site.

## 3. Users

| Role | Can do |
|---|---|
| Owner | Everything, including settings, pay runs and managers |
| Manager | Attendance, leave and approvals for their branch. No salary figures unless the owner allows |
| Accountant | Salary, advances, reports. No staff setup |
| Staff | Own check-in and check-out, leave requests, payslips, advances |

## 4. Modules

| Module | Exists | To add |
|---|---|---|
| Employees | Name, job, pay type, rate, login | Phone, address, joining date, exit date, ID documents, bank/UPI, emergency contact, edit, deactivate instead of delete |
| Work time | Daily status, overtime hours, check-in | Shifts, weekly off, holidays, check-out, hours worked, automatic late and half day, corrections with reason |
| Leave | "Leave" status | Types, balances, request and approval |
| Salary | Monthly and daily, overtime, late fine, advances | Salary revisions with effective date, bonus, deductions, hourly pay, pay-run states, payslip PDF |
| Advances | Give and recover monthly | Ledger view, skip or change a month, cash repayment |
| Reports | Monthly summary, CSV | Attendance register, salary register, advance ledger, cost trend |
| Admin | Late fine, location, backup | Branches, managers, password reset, audit log |
| Compliance | None | PF, ESI, professional tax |

## 5. Design

**Principles**
- Phone first, one hand, large touch targets.
- The home screen answers "what needs me today".
- Money screens show the calculation, not only the total.
- Draft before final. Destructive actions ask first. Prefer deactivate over delete.
- English, Hindi and one regional language. Icons beside words.

**Navigation**
- Owner: Home, Staff, Attendance, Salary, More (reports, leave, settings).
- Staff: Today (check-in and out), My month, Payslips, Leave.

**Key flows**
1. Add employee: name, phone, pay type and amount, shift. Everything else is optional and can come later.
2. Day: staff check in and out; owner sees only exceptions (absent, late, outside location).
3. Month end: review exceptions, preview, adjust with reason, finalise, pay, share payslip.

## 6. Architecture

**Recommendation: modular monolith.** One Spring Boot application with clear module boundaries (identity, employee, time, payroll, reporting, notification).

| Option | Trade-off | Verdict |
|---|---|---|
| Modular monolith | One deployment, simple transactions, modules can be split later | Choose |
| Microservices | Independent scaling, but distributed transactions and much more operations work | Not justified at this size |
| Managed backend service | Fast start, but leaves the Java and SQL stack you chose | Rejected |

```
Phone / browser (Angular, installable web app)
        | HTTPS
Reverse proxy
        |
Spring Boot: identity | employee | time | payroll | reports | notifications
        |                 |                  |
     MySQL             Redis          File storage (selfies, documents)
        |
  Encrypted off-site backups
```

- **Frontend:** Angular as an installable web app. Wrap it as an Android app later only if camera, GPS or notifications prove unreliable.
- **Offline:** queue check-ins on the phone and sync later, marked for owner review because device time and location can be altered.
- **Redis:** sessions, login limits, short caches. Never the only copy of anything.
- **Jobs:** scheduled tasks inside the application (day close, reminders, backups). Add a message queue only when a measured need appears.

## 7. Data model

| Table | Purpose |
|---|---|
| branch | Sites |
| user, role_assignment | Login, separate from employment |
| employee, employee_document | Person and job details |
| salary_revision | Pay type and amount with effective date |
| shift, shift_assignment, holiday | Expected work time |
| punch | Each check-in and check-out: server time, location, selfie, source. Never edited |
| attendance_day | Result per day, derived from punches, with manual override and reason |
| leave_type, leave_request, leave_balance | Leave |
| advance_ledger | Every amount given or recovered |
| pay_run, payslip, payslip_line | States: draft, finalised, paid. Each line records its source |
| audit_log | Who changed what, when, old and new value |

Rules: money as `DECIMAL`, never floating point; times stored in UTC with the business time zone; finalised payslips are never changed, corrections go into the next run.

## 8. Security and privacy

- HTTPS only. Passwords hashed. Phone OTP login and owner password recovery.
- Permissions enforced on the server, with tests that try to cross roles and branches.
- Selfies, location and ID documents are personal data. Collect consent, keep them only as long as needed, and allow deletion. Check obligations under India's Digital Personal Data Protection Act with a lawyer.
- Encrypt backups and documents. Keep secrets out of the code.

## 9. Compliance

PF, ESI, professional tax and labour law wage rules change and differ by state and business size. Keep rates and thresholds as dated configuration, and have a chartered accountant confirm them before any payslip relies on them.

## 10. Quality and operations

- Targets: screens load in under 2 seconds on a mid-range phone; no data loss beyond 15 minutes; restore within 4 hours.
- Tests: payroll rules with real examples, API and permission tests, browser tests of the three key flows.
- Delivery: Git, automated build and tests, separate test and live environments, database migrations only through Flyway.
- Monitoring: errors, failed backups and failed logins raise an alert. Practise a restore before going live.

## 11. Delivery phases

Each phase ends with something usable.

| Phase | Contents | Done when |
|---|---|---|
| 0. Foundation | Git, automated tests, audit log, module layout | Existing features still pass |
| 1. Employee and time | Employee details and edit, shifts, holidays, check-out, hours, automatic late | A full month of attendance needs no paper |
| 2. Payroll | Salary revisions, bonus and deductions, pay-run states, payslip lines and PDF | One real month matches your manual calculation |
| 3. Go live | Hosting, HTTPS, password recovery, saved selfies, off-site backup, consent | Staff use it from their own phones |
| 4. Team | Leave, managers, branches, notifications, languages | A manager runs a branch alone |
| 5. Compliance and payout | PF, ESI and tax reports; bank or UPI payout through a licensed provider | A month's filing and payout run from the app |

Run phase 2 next to your current method for one month before trusting it.

Status: phases 0 to 5 are built and run on this computer. Still open, because each needs an outside account or a
decision: hosting with HTTPS, SMS or WhatsApp messages, phone OTP login, sending money through a payment provider,
government filing formats, income tax (TDS).

## 12. Risks

| Risk | Response |
|---|---|
| Wrong salary | Examples as tests, draft and preview, line-level trace, parallel month |
| Fake attendance | Server time, location limit, selfie, owner review of exceptions. It reduces cheating but cannot remove it |
| Staff do not use it | Very short check-in, local language, manager can mark for them |
| Staff or manager sees others' salary | Server-side permission checks and tests |
| Scope grows too fast | Finish and use one phase before starting the next |

## 13. Decisions for you

1. Hosting provider and monthly budget (before phase 3).
2. Whether PF and ESI apply to your business (before phase 5; ask your accountant).
