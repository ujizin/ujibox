# Sync and the ujibox app

The ujibox app runs on a device. It shows the stored builds as a tree, in
the same order as `uji builds`:

```text
Shop
  feature/login
    1.4.0 (140)  3f9a01c2  2h ago
    1.4.0 (139)  77d0e4b1  1d ago
  main
    1.3.2 (132)  a91c0e2f  3d ago
Sample App
  …
```

`uji sync` copies the stored builds into the app storage on each device.

```sh
uji sync               # every running device
uji sync android       # Android devices only
uji sync "Galaxy S24"  # one device
```

## Auto-sync

Auto-sync is on by default. After a command adds or removes a stored build,
uji syncs the ujibox app on each running device of that platform. These
commands start an auto-sync:

- `uji build` and `uji install`, after a new build.
- `uji builds rm`, `uji builds pin` and `uji builds unpin`.
- `uji builds prune`, if it removed a build.

uji skips a device that does not have the ujibox app. Auto-sync never makes
a command fail: if a sync fails, uji shows a warning. uji does not boot a
device for an auto-sync.

To turn off auto-sync for one command, add `--no-sync`:

```sh
uji install --no-sync
```

To turn it off for all commands:

```sh
uji config auto-sync off
```

This writes `auto_sync = false` in the global config. Run
`uji config auto-sync on` to turn it on again, and `uji config auto-sync`
to see the current state.

### Sync only recent builds

To keep only the builds of the last days on the devices:

```sh
uji config auto-sync 2d     # the builds of the last 2 days
uji config auto-sync all    # every build again
```

This writes `sync_days = 2` in the global config, and turns auto-sync on.
The limit applies to auto-sync and to `uji sync`:

- A sync copies only the builds of the last 2 days, and the pinned builds.
- A sync removes older builds from the device. They stay in the store on
  the Mac.
- A build leaves the device at the first sync after it gets too old, not at
  the exact time.

While the ujibox app is open, it checks `index.json` every 2 seconds. A new
sync then shows in the app without a refresh.

## What sync copies

- **To an Android device:** every stored Android build, as APKs.
- **To an iOS simulator:** every stored simulator build, as `.app` bundles.
- **To a physical iPhone or iPad:** the list of the stored device builds,
  without the `.app` bundles. The phone cannot install them, and the Mac
  installs from its own store.

After a sync, the device has the same builds as the store. If a build left
the store, sync removes it from the device. A second sync copies only the
builds that are new.

Sync does not copy a build that you deleted in the ujibox app. The build
stays in the store on the Mac. See [Delete builds](app.md#delete-builds).

!!! warning "iOS cannot install builds from the app"
    Do not expect the ujibox app to install a build on iOS. iOS does not let
    an app install other apps, on a device or on a simulator. On iOS, the
    ujibox app shows the builds and copies the install command. Paste that
    command in a Mac terminal to install the build. On a physical iPhone,
    Universal Clipboard can carry the command to your Mac.

## Device layout

uji writes into the storage of the ujibox app:

| Platform | Directory |
|---|---|
| Android | `/sdcard/Android/data/<sync_package>/files/ujibox` |
| iOS simulator | `<data container of sync_bundle_id>/Documents/ujibox` |
| Physical iOS device | The same folder, through `devicectl device copy` |

```text
ujibox/index.json
ujibox/deleted.json                      (written by the app)
ujibox/builds/<build-id>/manifest.json
ujibox/builds/<build-id>/<name>.apk      (or <name>.app; none on a physical iOS device)
```

`devicectl` cannot delete a file on a physical device. When a build leaves
the store, its folder on the device stays, empty. The app reads only the
builds in `index.json`.

The app writes `deleted.json` when you delete builds in it:
`{"builds": ["<build-id>", ...]}`. uji reads it at each sync and leaves those
builds out. uji does not write the file.

Install the ujibox app before the sync; see [The ujibox app](app.md).
Set its package and bundle id with `sync_package` and `sync_bundle_id` in the
global config.

### Write order

uji writes in this order, so the app never shows a build that is not
complete:

1. The artifact of each new build.
2. The `manifest.json` of each new build.
3. `index.json`, through a temporary file and a rename.
4. The removal of the builds that are not in the index.

## `index.json`

The app reads only `index.json`. Each build row has all the fields a list
row needs.

```json
{
  "schema": 1,
  "updated_at": "2026-10-22T17:18:25Z",
  "host": "my-mac",
  "platform": "android",
  "apps": [
    {
      "id": "shop",
      "name": "Shop",
      "branches": [
        {
          "name": "feature/login",
          "detached": false,
          "builds": [
            {
              "id": "01M5J9PKMND810HTS059E7SR92",
              "package_id": "com.example.shop.dev",
              "version": { "name": "1.4.0", "code": "140" },
              "sha": "3f9a01c2…",
              "commit_url": "https://github.com/example/shop/commit/3f9a01c2…",
              "dirty": false,
              "pinned": false,
              "created_at": "2026-10-22T14:30:12Z",
              "size": 84123456,
              "manifest": "builds/01M5J9PKMND810HTS059E7SR92/manifest.json",
              "install": {
                "kind": "apk",
                "file": "builds/01M5J9PKMND810HTS059E7SR92/app-dev-debug.apk"
              }
            }
          ]
        }
      ]
    }
  ]
}
```

- Apps, branches and builds are in order, newest first.
- All paths are relative to the `ujibox` directory.
- `commit_url` is the web page of the commit. uji makes it from the `origin`
  remote for GitHub, GitLab, Bitbucket and hosts with the same URL form. It
  is missing if the checkout has no remote, or if the host is Azure DevOps.
- On a detached HEAD, the branch `name` is `@<worktree>` and `detached` is
  true.

### `install`

| `kind` | Platform | Fields | What the app does |
|---|---|---|---|
| `apk` | Android | `file` | Installs the APK with the Android PackageInstaller |
| `command` | iOS | `command` | Copies the command to the pasteboard |

On a simulator, the `command` looks like this:

```sh
xcrun simctl install 1A2B3C4D-0000-4000-8000-000000000001 '/Users/me/Library/Developer/CoreSimulator/Devices/…/Documents/ujibox/builds/01M…/Shop Dev.app'
```

The command contains the UDID of the simulator and the path of the synced
copy. It works while that copy exists, until a later sync removes the build.

On a physical device, the `command` installs the stored build from the Mac:

```sh
uji install -b 01M5J9PKMND810HTS059E7SR92 00000000-0000000000000001
```

It works while the build is in the store of that Mac.
