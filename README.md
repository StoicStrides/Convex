# Convex

Converts nearly any file into nearly any other of its kind, losing as little as possible. For Windows, on Intel, AMD and Snapdragon. Completely offline, with no telemetry.

- **Exact wherever that's possible.** Video and sound are moved into the new file untouched when it can hold them, JPEGs go into PDFs and JPEG XL whole, and results that are meant to be exact are compared with the original.
- **Honest about the rest.** Every choice says what would be lost before anything is converted.
- **Never touches the original,** and never writes over anything.

Drop files or whole folders in, right-click them in File Explorer, or have a folder watched.

## How it's put together

- `src/main/kotlin/app/convex/core` is the engine. `Formats.kt` lists every format, `Planner.kt` picks the way, and `Pictures.kt`, `Media.kt`, `Papers.kt` and `Archives.kt` do it.
- `src/main/kotlin/app/convex/app` is what the program does, and `ui` how it looks.
- `engines/fetch.sh` collects the converters while building, and `engines/helper.py` covers what they can't do.
- `installer.iss` makes the installer.

The build tests real conversions with the real converters on both kinds of processor, then installs the program and has it check itself.

See `THIRD-PARTY.md` for everything that it's built on.
