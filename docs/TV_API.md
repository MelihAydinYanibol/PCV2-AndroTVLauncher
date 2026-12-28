# PCV2 TV API (version 1)

What the launcher expects from the PCV2 server (`serverside/tv.py`, added in
[PCV2 pull request 33](https://github.com/MelihAydinYanibol/PCV2/pull/33)). With an older
server the launcher uses each kid's "Daily limit when PCV2 can't be reached" from its Admin page.
`tools/mock_server.py` implements everything below in about 90 lines.

Requests carry `Authorization: Bearer <token>`. Use PCV2's `TV_TOKEN`: it opens only the
endpoints below. `DASHBOARD_API_TOKEN` also works, but it can change everything in PCV2, so it
doesn't belong on a device in the living room.

Answers use PCV2's usual envelope: `{"status": "success", "data": {...}}`.

## GET /api/tv/status

Used by **Test connection**. Any `data` object will do, e.g. `{"api": 1}`.

## POST /api/tv/sync

Sent when a kid signs in, every 30 seconds while they watch, and when they sign out or the
TV turns off. Usage that could not be delivered is sent again later, also when nobody is
signed in.

```json
{
  "device": "living-room",
  "user": "deniz",
  "date": "2026-12-27",
  "time": "2026-12-27T15:04:05+03:00",
  "active": true,
  "app": "com.google.android.youtube.tv",
  "usage": {
    "2026-12-26": {"OVERALL": 5400, "com.netflix.ninja": 5100},
    "2026-12-27": {"OVERALL": 1260, "com.google.android.youtube.tv": 1200}
  }
}
```

| Field | Meaning |
|---|---|
| `user` | "Name in PCV2" from the launcher's Admin page |
| `active` | `false` = the kid has signed out, this only delivers usage |
| `app` | app in front, or `null` on the launcher |
| `usage` | same shape as `timeusage.json`: **totals in seconds** for that day on this TV |

`usage` holds totals, so **replace** the stored value for (user, date, device), never add to
it. Repeated requests are then harmless. `OVERALL` includes time on the launcher itself.
With several TVs, add the devices together when working out the time left.

Answer:

```json
{
  "status": "success",
  "data": {
    "server_date": "2026-12-27",
    "allowed": true,
    "remaining_seconds": 2340,
    "reason": null,
    "message": null,
    "blocked_until": null,
    "locks_at": 1798401600,
    "apps": {"com.google.android.youtube.tv": {"remaining_seconds": 600}}
  }
}
```

| Field | Meaning |
|---|---|
| `allowed` | **required**; `false` closes the TV for this kid at once |
| `remaining_seconds` | time left now, after the usage just sent, exceptions, and the next night lockdown (use the smallest); `null` = no limit |
| `reason` | when not allowed: `"limit"`, `"lockdown"` or `"disabled"`; picks the text shown |
| `message` | optional text shown instead of the standard one |
| `blocked_until` | optional Unix time. With it a block also survives a lost connection or midnight; send it for night lockdown |
| `locks_at` | optional Unix time when the next night lockdown starts. Usage only counts while an app is open, so without it bedtime would not come closer offline |
| `apps` | optional per-app limits by package name; `0` = blocked today |
| `server_date` | optional; lets the TV correct a wrong clock |

The launcher counts `remaining_seconds` down by itself between answers, so a dropped
connection never gives extra time. More time granted in PCV2 arrives within 30 seconds, or
at once with **Check again** on the "Time's up" screen.

Status codes: `401`/`403` bad token, `404` endpoint missing, `502`–`504` shown as offline.
Answer unknown users with an error (e.g. `400`), so the offline limit applies.

## POST /api/tv/presence

Optional; the launcher ignores the answer. Sent when somebody signs in or out, when they open or leave
an app, and every minute while they are signed in. Admin is reported as the user `Admin`.

```json
{
  "device": "living-room",
  "session": "1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed",
  "user": "Deniz",
  "pcv2_user": "deniz",
  "seconds": 1500,
  "watched": 1260,
  "watching": true
}
```

| Field | Meaning |
|---|---|
| `session` | random, new for every sign-in |
| `user` | the name on the TV; missing = nobody is signed in |
| `pcv2_user` | "Name in PCV2" for kids, `null` for adults |
| `seconds` | since the sign-in |
| `watched` | of these, how long an app was open |
| `watching` | an app is open right now |

A TV that loses power can't sign out, so treat it as empty when no report has come for 150 seconds.

## Sign-in with a phone

Optional. The TV shows `url` as a QR code; the page behind it, on PCV2, does the passkey part.

- `POST /api/tv/passkey/requests` with `{"kind": "login", "device": "living-room"}`, or
  `{"kind": "register", "user_id": "a1b2c3d4", "name": "Parent", "device": "living-room"}` to set up a phone.
  Answers `{"id": "…", "url": "https://…", "expires_in": 180}`. `409` means PCV2 isn't set up for passkeys.
- `GET /api/tv/passkey/requests/<id>`, every 1.5 seconds while the code is on screen, answers
  `{"state": "waiting"}`, `{"state": "expired"}` or, once, `{"state": "done", "user_id": "a1b2c3d4"}`.
- `DELETE /api/tv/passkey/requests/<id>` when the code leaves the screen.
- `DELETE /api/tv/passkey/users/<user_id>` removes all phones of a user.

`user_id` is the launcher's own id for a user, not the name in PCV2.
