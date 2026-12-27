# PCV2 TV API (version 1)

What the launcher expects from the PCV2 server (`serverside/secondary_api.py`). These
endpoints **do not exist in PCV2 yet**. Until they do, the launcher uses each kid's
"Daily limit when PCV2 can't be reached" from its Admin page.
`tools/mock_server.py` implements everything below in about 90 lines.

Requests carry `Authorization: Bearer <token>`. PCV2's existing `DASHBOARD_API_TOKEN`
works as is, but it can change everything in PCV2. A separate `TV_TOKEN` that only opens
`/api/tv/*` (like `WIDGET_TOKEN` does for the widget) is safer for a device in the living room.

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
| `apps` | optional per-app limits by package name; `0` = blocked today |
| `server_date` | optional; lets the TV correct a wrong clock |

The launcher counts `remaining_seconds` down by itself between answers, so a dropped
connection never gives extra time. More time granted in PCV2 arrives within 30 seconds, or
at once with **Check again** on the "Time's up" screen.

Status codes: `401`/`403` bad token, `404` endpoint missing, `502`–`504` shown as offline.
Answer unknown users with an error (e.g. `400`), so the offline limit applies.
