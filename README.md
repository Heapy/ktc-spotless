# ktc-spotless

[Spotless](https://github.com/diffplug/spotless) formatting steps for **Kotlin Toolchain 0.14.1 and 0.15.0**,
using `com.diffplug.spotless:spotless-lib:4.11.0` directly. No Gradle installation is needed.

## Install and configure

Use `ktc-plugins` 0.4.0 or later to read the tested toolchain versions.

```sh
./ktc-plugins add Heapy/ktc-spotless --tag v0.1.1
```

The installer registers `plugins/spotless` and records the resolved commit in its lockfile.
Use `--commit <full-SHA>` for an immutable source reference. Enable per consumer module:

```yaml
plugins:
  spotless:
    enabled: true
    excludes: ['vendor/**']
    formats:
      kotlin:
        includes: ['**/*.kt']
        licenseHeaderFile: license-header.txt
      misc:
        includes: ['**/*.md', '**/*.yaml', '**/*.yml', '**/*.sh', '**/.gitignore', '**/Dockerfile']
        spacesPerTab: 4
```

Put the exact header, including comment delimiters and any blank line after it, in
`license-header.txt`. Paths are relative to each consuming module, including when the
configuration comes from a shared template. A child module can use `../license-header.txt`.
The settings belong to the build plugin and do not add dependencies to your library.

## Run

```sh
./kotlin check spotlessCheck
./kotlin do spotlessApply
# Select a consumer:
./kotlin check spotlessCheck -m example
```

Checks report the format name, relative file path and first changed line, and never write.
Ordinary `./kotlin check` includes `spotlessCheck`. Formatting is an explicit command;
build/compilation never runs `spotlessApply`. Each module computes all changes before
writing, so malformed headers and conflicting file groups fail without partial formatting.
Writes are not transactional against I/O failures; separate modules are independent tasks.

## Settings

`formats` is a required, non-empty map of named groups. Top-level `excludes` applies to
every group. Per-format settings:

| Setting | Default | Meaning |
| --- | --- | --- |
| `includes` | required | Non-empty list of module-relative Java glob patterns |
| `excludes` | `[]` | Additional exclude globs |
| `licenseHeaderFile` | empty (off) | UTF-8 header file |
| `licenseHeaderDelimiter` | Kotlin file annotation or package | Regex matching the first body line (see below) |
| `trimTrailingWhitespace` | `true` | Spotless trailing whitespace step |
| `leadingTabsToSpaces` | `true` | Spotless indentation conversion |
| `spacesPerTab` | `4` | Positive number of spaces per leading tab |
| `endWithNewline` | `true` | Spotless final newline step |
| `lineEndings` | `lf` | `lf`, `crlf`, or `preserve` (first existing line ending) |

Steps run in this order: license header, trailing whitespace, indentation, final newline,
then line-ending conversion. The adapter verifies that the result is stable on a second pass.
Spotless supplies the formatting semantics; this adapter supplies discovery, settings and tasks.

The default header delimiter is `(?:@file:|package )`, which preserves Kotlin `@file:` annotations. Package-less Kotlin,
scripts and other languages need an appropriate delimiter. Missing delimiters fail rather
than guessing. Spotless replaces everything before the delimiter; choose it to retain all
source declarations and annotations. Header year tokens use Spotless's default preserve mode.

Files are UTF-8. Globs use `/` on all OSes; `**/` also matches root-level files. Selection
does not follow symlinks and skips nested modules, `.git`, `.gradle`, `.gradle-cache`,
`.kotlin`, `.amper`, `.idea`, `build` and `node_modules`. A directory exclusion prunes its
subtree. Different format groups must select disjoint files. `.gitignore` is not evaluated;
add explicit exclusions for local files that should remain outside formatting.

This first adapter exposes Spotless's generic whitespace and license steps. Language
formatters such as ktlint, ktfmt, Prettier and Eclipse, Git ratcheting, `.gitattributes`
line endings and the complete Gradle/Maven DSL are not implemented. Existing `ktc-ktlint`
can supply Kotlin syntax formatting alongside these checks. The adapter does not read
`.editorconfig`; its own explicit settings control the supported steps.

## Verify

```sh
./kotlin test --platform jvm
./kotlin check spotlessCheck -m example
kotlinr scripts/integration.main.kts
```

Tested with Kotlin Toolchain 0.15.0 (Kotlin 2.5.0, JDK 25). The plugin follows toolchain
compiler/JDK defaults. Its module declares Spotless and the SLF4J runtime it needs;
consumers do not configure those dependencies. The script needs a Kotlin script runner
and JDK 25. CI runs the same unit and integration checks on Linux, macOS and Windows.

Tests cover real Spotless output, read-only checking, apply idempotence, annotations,
LF/CRLF, exclusions, module ownership, symlinks (Unix hosts), overlapping groups, malformed
configuration and preflight before writes. Integration tests run the public KTC commands
on disposable consumers and retain failed fixtures under `build/` for diagnosis.

Extracted from the migration of [kotaml](https://github.com/Heapy/kotaml), replacing its
local `source-policy` implementation. Licensed under [Apache-2.0](LICENSE).
