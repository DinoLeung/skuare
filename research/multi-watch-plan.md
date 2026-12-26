# Multiple connected watches plan

Several watches connected at once. The pairing screen shows which paired watches are connected,
and the watch screens open for the one the user picks, instead of opening as soon as a watch
connects. Needed before the GBD-H2000, which is expected to keep its connection open.

Branch 1 is merged (PR #56), its device checks are still open. Branch 2 was written once
(2026-11-16, never run on a device) and discarded, so the peripheral id column could go in first.
It was written again on 2026-12-12 (`refactor/connection-registry`, #89), ahead of kasio, and
merged the same day (PR #108), its device check is still open. Branches 3 and 4 wait for kasio.

## What blocks it today

- `WatchConnectionManager` holds one connection per id in `ConnectionRegistry`. It used to connect
  one watch at a time (a connect from the app disconnected the other watches, and a background
  connect returned `Busy` if any watch was connected), branch 4 lifted that.
- `PairingScreenViewModel.connect()` calls `onConnect()` right after the session, and so does
  its collector of `pendingForegroundWatch` (a watch held after a lower-left long press while
  the app was closed).
- `WatchSyncService` has one `session` job, `AndroidWatchConnectionNotifier` one
  `connectionActive` flag and one notification.
- `RootNavGraph` pops the pairing screen when the watch screens open, so back exits the app.

`Watch` has no shared state, several instances can run side by side.

## Decisions

- Each connected watch gets its own ongoing notification, tapping it opens that watch's
  screens. Opening the app from the launcher shows the list. This replaces the automatic
  opening after a lower-left long press while the app was closed.
- A connected watch nobody opens stays connected until it times out by itself, no timeout of
  our own.
- `PairedWatch` gets a `peripheralId` column, see below.
- Connecting from the app no longer opens the watch screens, the user taps the connected card.

## iOS compatibility

iOS never exposes the MAC address and can't reach a peripheral by one. A peripheral has a UUID
that iOS assigns per phone, and reconnecting or waking the app for a watch is done with that
UUID. The address is only known after connecting, from the watch's 0x10 reply. See
`ios-app-plan.md`.

Rules for every branch:

- `PairedWatch.address` stays the primary key. Anything about a connected, paired watch keys on
  it: the list, forget, sync records, the connected status.
- A connection is identified by the peripheral identifier (`Watch.id`: the address on Android,
  the UUID on iOS), known before connecting on both.
- `PairedWatch.peripheralId` stores that identifier when pairing, so a paired watch can be found
  before connecting, and so `WatchPresenceMonitor.register` has what iOS needs to start a
  pending connect.
- `WatchConnectionNotifier` calls take the `Watch.id` as an opaque key, never the address.
- A notification tap goes into a small common class holding "open this watch id" requests,
  collected by the common nav graph. Android's activity feeds it, an iOS notification delegate
  can later.
- The one-session-per-watch guard lives in the common registry and session handler, not in
  `WatchSyncService`.
- No new `expect` declarations, `rememberWatchPicker` stays the only one.

## To do

Branches 3 and 4 come after the kasio library plan (`research/library-module-plan.md`), which
lands first. By then `WatchConnectionManager` and `ConnectionRegistry` are app code, and
`Watch.state` is kasio's connection state rather than Kable's `State`. See "Order against other
plans" there. Branch 2 went before kasio, the user's call on 2026-12-12, so kasio's branch 2
moves `ConnectionRegistry` instead of `SingleConnectionSlot`.

The list and its navigation come before several connections: they work with one watch, and
several connections need them (a status to know when a watch can be opened, a way back to the
list, more than one held watch).

Branch 1, `feat/peripheral-id-column` (PR #56):

- [x] `PairedWatch.peripheralId: String?`, database v10 as a Room auto-migration like v2–v9
      (never destructive, it would wipe the install token). Existing rows start with null and
      are filled on the next connect
- [x] `PairedWatchDao` / `PairedWatchRepository.findByPeripheralId` matches `peripheralId` or
      `address` in one query, so a row from before the migration is still found before
      connecting on Android, where the two are the same. A peripheral id match comes first.
      Without it the first background sync after the update loses the stored advertised name and
      custom model. A UUID never equals an address, so it is safe on iOS
- [x] `Watch.id` and `ConnectedWatch.id` from the peripheral identifier, `pair` stores it,
      a background session stores it when missing or changed, writing only that column. The demo
      watch has the id `Watch.DEMO_ID`. A row found only by address after connecting (iOS, no or
      an old id) still gives the watch its custom model before the time is adjusted, and a watch
      the platform connected without its advertised name gets the stored one, so a known watch
      keeps its model
- [x] The stored watch is looked up by peripheral id (`Watch.idOf`) before connecting:
      `WatchConnectionManager.connect()` for a connect from the app, `runBackground` for a
      background session, which passes it to `connectIfIdle`. The top-level
      `initialNotificationName(stored, advertisedName)` replaces
      `resolveInitialNotificationName` and names the notification from that row.
      `runBackground` drops its `address` parameter
- [x] Tests: migration, repository (a row with and without `peripheralId`), session handler
- Device checks (user), on Android unless noted:
  - [ ] A background sync of a watch paired on 0.2.0 (upgrade, row with no id) shows its stored
        name in the connecting notification and fills the id in. Pairing a new watch stores its
        id
  - [ ] Pairing a known watch again from the app keeps its stored name and model, and an
        unrecognised watch keeps its adjusted custom model
  - [ ] Forgetting a watch while its background sync runs: it stays forgotten, no row comes back
  - [ ] Two paired watches: each background sync finds its own row, no two rows hold the same
        peripheral id
  - [ ] Stopping a search while a watch connects releases the connection and clears the
        notification
  - [ ] Starting a connect from the app while a background sync is connecting, then stopping it:
        the sync's notification stays and ends normally
  - [ ] A background sync that times out while the app's connection holds the watch leaves no
        connection open
  - [ ] Saving a custom model still rebuilds the watch screens, saving an unchanged one doesn't
        discard unsaved changes
  - [ ] iOS, once background sync has a caller: a watch reconnected without its name gets its
        stored name and model

Branch 2, `refactor/connection-registry` (#89, no behaviour change):

- [x] `ConnectionRegistry` replaces `SingleConnectionSlot`: one connection per id, connecting
      serialized per id so different watches can connect at the same time, released when the
      disconnection is observed. `connect(id)` replaces only the same id,
      `connectIfAbsent(id)`, `disconnect(id)`, `values` as a `StateFlow` of a map. Tests
      replace `SingleConnectionSlotTest`. Also `evict(id)`, which lets a watch go without
      reporting its end: the app's connect lets the other watches go with it, a disconnect
      observed later would end the new watch's notification
- [x] `WatchConnectionManager`: `watches`, `find(id)`, `findByAddress(address)`,
      `disconnect(id)` instead of `watch` and `requireWatch()`. It still connects one watch at
      a time (a mutex around both connects, the app's connect releases the others, the
      background one returns null if any watch is connected) until branch 4
- [x] `WatchSessionHandler.forget` disconnects the watch by address
- [x] Watch screens open for a watch id: `RootNavGraph` keeps the id like `watchStartRoute`,
      `NavBarScaffold` finds the watch and goes back to the pairing screen if it is gone. That
      also covers the app restored after its process was stopped, where `requireWatch()` would
      have thrown (not checked on a device)
- [x] The six view models take their `Watch` as a constructor parameter, passed with
      `parametersOf(watch)`. Remove the Koin `factory { requireWatch() }`
- [x] A test that builds the view models through Koin's module verification, so a wiring
      mistake fails in CI rather than on a device. Adds `koin-test`. `verify()` is JVM only, so
      `KoinModulesVerifyTest` is in `androidUnitTest`, and `UiModuleTest` in `commonTest`
      builds the six view models through `uiModule`
- [x] `pendingForegroundWatch` and the automatic opening stay as they are
- [ ] Device check (user): connect, save, disconnect, background sync, lower-left long press
      with the app closed, the watch screens after the process was stopped
- [x] Once #108 is merged: update kasio issue #103 (branch 2 of `library-module-plan.md`) to
      move `ConnectionRegistry.kt` and `ConnectionRegistryTest` instead of
      `SingleConnectionSlot.kt` and `SingleConnectionSlotTest`. If kasio branch 2 lands first,
      rebase #108 onto its app package instead

Branch 3, `feat/select-connected-watch` (still one watch at a time):

- [x] Connection status per watch: `Connecting`, `Syncing` (a session is running), `Ready`.
      `WatchSessionHandler.connections` from `WatchConnectionManager.connecting`, the sessions
      the handler counts per id (from before connecting until disconnected or kept) and the
      watches the manager is letting go, which show nothing. No Kable `State`
- [x] `PairedWatchCard` shows the status, matched by address (as the id on Android, or the one
      the watch reported), so on iOS only once the watch reported it. A `Ready` card has Open and
      Disconnect buttons, the card itself isn't clickable (the user's call). A `Syncing` one
      can't be opened, the background session disconnects it when done
- [x] Remove both automatic openings and `pendingForegroundWatch`, a held watch is a `Ready`
      one. `WatchSyncService` waits for that watch to disconnect instead
- [x] `NavBarScaffold` opens only a `Ready` watch (`findReady`). After a process restore,
      background sync may have connected the restored watch id again, and its session may
      still be running
- [x] The pairing screen stays on the back stack. Back from the watch screens returns to the
      list and keeps the connection, with a confirmation if there are unsaved changes. Also a
      back arrow in their title bar. The demo watch has no card, it still opens straight away
      and back disconnects it
- [x] Until branch 4b: the one notification opens the app on the list, also after a lower-left
      long press with the app closed, and connecting another watch from the list still
      disconnects the connected one
- [x] A new watch that fails to pair, or whose pairing is cancelled, is disconnected: it has no
      card to do it from. The error is shown in a snackbar on the list, but no card while a new
      watch pairs (the user's call)
- [ ] Device check (user): connect and stay on the list, open, back and open again, unsaved
      changes confirmation, disconnect from the card, forget a connected watch, lower-left
      long press with the app closed

Branch 4, `feat/multi-watch-connections`:

- [x] Lift the one-at-a-time rule: the app's connect leaves other watches alone, background
      sync is `Busy` only when that same watch is connected
      Connects are serialized per watch id (`WatchConnectionManager` keeps one lock per id, the
      user's call on 2026-12-22), so two watches connect at the same time and a background
      connect for a watch the app is connecting waits, then finds it connected. A connect
      still replaces its own watch. `connectIfIdleWatch` is the seam tests use, like `connectWatch`.
      A background connect for a watch the user is disconnecting waits until it is dropped, then
      connects it (#206)
- [x] `WatchConnectionNotifier` calls take the watch id
- [x] Android: one ongoing notification per connected watch, each with its own id (`ConnectionNotices`
      hands them out, never shared by two watches) and its own Connected, Syncing or Saving
      location state. The service's own notification moves to a connected watch's when its watch
      disconnects, so the service stays foreground while any is connected. Find phone's takes the
      service's place while it rings, the watches' are taken down and return when it stops. A
      watch that disconnected keeps its notification until the background session ends. Syncing
      and Saving location show the watch's name under them
- [x] Android: one job per watch in `WatchSyncService`, stopped only when no watch is connected.
      A kept watch's job ends when `runBackground` returns (`awaitReleased` is gone), its
      notification and the service stay through the connection. `isServiceIdle` and
      `backgroundSyncNotice` take the ids of the watches with a job. `ConnectionNotices.releaseEnded`
      still asks whether any job runs, so an ended watch's notification waits for the others' jobs.
      A watch that was let go while its phone location is still saved gets a second job for its next
      press (`BackgroundSessions`, #244)
- [ ] Device check (user, #164): one watch, a background sync, a lower-left long press that
      keeps the watch, and the service stopping after it disconnects
- [x] Each notification has its own `PendingIntent` and carries its watch id, otherwise Android
      reuses one intent and every notification opens the same watch. Matched by data, not a
      request code made from the id, so two ids never share one. It is an explicit intent with
      its own action, not the launcher's: that one only brings the task to the front and never
      reaches `onNewIntent`. Today's single notification carries
      the id of the watch it shows; the find phone one still opens the list
- [x] Common open requests (`WatchOpenRequests`): hold the last "open this watch id" until
      `RootNavGraph` collects it, consumed once. `MainActivity` feeds it from `onNewIntent` (`singleTop`) and from
      `onCreate`, the cold start after a lower-left long press with the app closed, but not
      again when the activity is recreated
- [x] An open request only opens a `Ready` watch, a `Syncing` one opens once it is `Ready`, a
      watch that is gone shows the list
- [x] Opening another watch while the open one has unsaved changes asks the same confirmation
      as back (`LeaveDialog`). The list can't open one while the screens are on top, so it is
      a request from outside, e.g. a notification tap, that asks. It waits for the answer
- [x] README: tick "Handle multiple paired watches are connect"
- [x] Watch screens with unsaved changes left for another watch are set aside, not dropped, until
      its screens have it. A watch that goes in between brings them back (#233)
- [ ] Device check (user): two watches connected, both notifications and tapping each (app
      open, in the background, and closed), opening each from the list in turn, a background
      sync of one while the other is open, switching with unsaved changes, a search for
      another watch while one is kept by a lower-left long press (the search no longer stops, and skips
      the kept watch if it still advertises), opening a kept watch while another one pairs,
      starting the demo watch while a found watch pairs (the pairing carries on, `startDemo` only
      stops the scan, as opening a watch does), disconnecting a watch from its card during a search
      (the search stops and the watch isn't paired again, #205)

## Left for the GBD-H2000 work

- A per-model "keep connected" flag, so a background session doesn't disconnect after syncing.
- Reconnecting after a drop. The Companion Device Manager only reports a watch that is
  advertising, an always-connected watch needs its own reconnect path.
