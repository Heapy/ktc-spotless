# Spotless plugin

Install with `ktc-plugins add Heapy/ktc-spotless --branch main` and configure named
`plugins.spotless.formats` with module-relative `includes` globs. Each format supports
an optional `licenseHeaderFile` / `licenseHeaderDelimiter`, `trimTrailingWhitespace`,
`leadingTabsToSpaces`, `spacesPerTab`, `endWithNewline` and `lineEndings`.

`./kotlin check spotlessCheck` checks without writing; `./kotlin do spotlessApply`
explicitly applies formatting. Uses the actual Spotless library, version 4.11.0.

See https://github.com/Heapy/ktc-spotless for complete configuration and boundaries.
