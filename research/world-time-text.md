# Texts on the World Time slots

Shows something useful on the watch without a firmware change, by writing it as the city name of a
World Time slot at each time sync. The App settings screen turns it on and picks a text for each
slot.

## How it's written

The city name records already written at every time sync (`1F <position> <18 bytes>`) carry the
text instead of the city's name for a slot that has one, e.g. `1F 02 46 55 4C 4C 20 4D 4F 4F 4E 00 …`
for `FULL MOON` on slot 2. The short name record of that slot (`1F <position + 6>`) carries a text
of up to 3 characters, or the city's code if there is none. The clock (`1D`), the time zone (`1E`)
and the coordinates (`24`) keep the city's values.

The official app's connect-time sync doesn't open the clocks update session (`21 00 01` …
`21 01 01`). It only wraps the writes the user starts from its time zone screen in it. So a sync
that writes texts, or that puts city names back, writes the clocks inside that session, as
`writeClocksTimezones` does. Other syncs are unchanged, no session.

All texts go out in the same session, with the city names of all the other slots. Turning the
setting off, or setting a slot back to its city, marks the city names for restoring, the next
successful sync writes them back in a session and clears the mark. A slot with nothing to show at a
sync gets its city name back too, rather than keeping an old text, and the others aren't affected.

City names are ASCII, which is the same in the Casio charset. The texts are encoded in that charset
like reminder titles. That a city name shows its characters above ASCII the same way is an
assumption, no capture has one. Characters it doesn't have are replaced or dropped before.

## Where it shows

Confirmed on a GW-BX5600, with the watch's temperature as the text (`34C`), the first thing tried:

- The slot's **name** shows in World Time mode. Two slots written in one session both show theirs, a
  day counter on slot 1 and a contact on slot 2.
- The short name shows as the 3-letter code on the **main face**, also when it isn't a city's. The
  official app writes blanks there for a user-set city.

Not the home clock (position 0): its name is the home city. The App settings screen offers as many
slots as the paired watch with the most clocks has besides its home clock: 5 for `CLASSIC_SQUARE`, 2
for `MIP_SQUARE`, 1 for `DW_SQUARE` and `CASIOAK`. It offers 2 with no watch paired. A sync skips the
slots its watch doesn't have. Slots 3 to 5 haven't been tried on a watch.

## The texts

| Option | Name | Code | City name stays if |
|---|---|---|---|
| Sunrise and sunset | `RISE 0609 SET 1655` | the city's | no coordinates for the home city and no city picked, no sunrise or sunset that day |
| Moon phase | `WAXING 40%`, `FULL MOON` | `40%`, `100` | |
| Day counter | `TRIP 16 DAYS`, `TRIP TDY`, `TRIP -3 DAYS` | `16D`, `TDY`, `100` | no date set |
| Next reminder | `18 DEC DENTIST` | `2D` | none due, none on the watch, a failed read |
| Contact | `SAM 5550142` | `SAM` | both fields empty |
| Your own text | as typed, in upper case | the text if it's 3 characters or fewer | empty |

- A GW-BX5600 shows a name in World Time mode on two lines of 9 characters. It doesn't scroll, and cuts
  after the 9th, also in a word: `WAXING 43%` showed as `WAXING 43` and `%` (photos, 2026-12-16). So the
  first part is filled up with spaces to 9 characters, e.g. `WAXING   43%`. The table shows one space.
  A part longer than 9, e.g. a number of 10 digits, isn't arranged. Other watches may show it differently.
- The main face shows the codes of both World Time slots, each with its time.
- A contact is a name of up to 7 characters and a number of up to 10 digits, which with the space
  fill the 18 characters. A longer number is left out, never cut.
- They are as of the last sync. Days are counted from the date at the home clock.
- A change in App settings is written to a connected watch about a second later, with a time sync.
- Saving the Timezones screen writes every city name too, so it writes the texts again in the same
  session, for the home clock being saved.
- Sunrise and sunset use NOAA's solar calculator formulas, the moon phase the short formula of
  Meeus, Astronomical Algorithms, chapter 48. Both are calculated on the phone, offline.
- Sunrise and sunset are for the home city, or for a World Time city picked for the slot. A picked city
  uses its own coordinates, date and time, with DST from the phone's rules, and doesn't need the home
  clock. Only the slot's name changes, not its clock, time zone or coordinates.
- Home cities have no coordinates of their own, they come from the World Time city of the same
  name. 402 of the 597 home cities have none. The time zone or its UTC offset must match too:
  Victoria is in Australia in one table and in the Seychelles in the other, San Juan in Argentina
  and in Puerto Rico.
- The next reminder is read with the reminder requests of the Reminders tab, before the clocks
  session opens, once even if several slots show it, and never written. The GW-BX5600 has no reminders as far as skuare knows
  (`WatchModel.MIP_SQUARE`), so the option has nothing to show there. App settings
  offers it only if a paired watch has reminders.

- Sunrise and sunset use the formulas of NOAA's solar calculator, the moon phase the short formula of
  Meeus, Astronomical Algorithms, chapter 48.
- On Android, the Companion Device Manager counts a watch as present for 2 minutes after it stops
  advertising (`NOTIFY_DEVICE_LOST_DELAY` in Android 13) and doesn't report one that returns sooner. So
  skuare looks for paired watches itself while it's on screen.

## Open questions

- Whether a 1F write outside the session, as on every time sync, keeps a changed name. A sync
  without a session did change a slot's name to `(UTC)` on a GW-BX5600, so it likely does, and
  the session could be dropped from the sync again.
- How other watches show a name with spaces in it, and one as long as 18 characters.
- What the watch does with a monthly or yearly reminder in a month or year without its day. skuare
  skips to the next one that has it.
