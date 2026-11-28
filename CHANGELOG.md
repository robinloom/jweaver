# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

---

## [Unreleased]

### Changed
- All packages are now `@NullMarked` (JSpecify); nullable returns and parameters
  such as `TypeWeaverResolver.resolve` and `WeavingContext.weaveIfKnownType` are
  annotated with `@Nullable`
- Weaving stops expanding after 1000 objects and collections, so shared
  sub-graphs can no longer produce huge output; cut-off objects show `Type[...]`
- Objects cut off by the depth limit are now marked, e.g. `next=Node[...]`,
  instead of looking like objects without fields
- `CharSequence`s longer than 1000 characters are now cut off
  when rendered, e.g. `"abc..." (5000 chars)`, so a single huge value can no
  longer flood logs
- Lowered the minimum supported Java version from 25 to **21**. The code is
  compiled with `--release 21` and CI now tests against Java 21 and 25

### Fixed
- Maps containing a `null` key are rendered instead of failing with `[?]`/`[error]`

## [4.2] - 2026-11-08

### Added
- Added weavers for `Throwable`, `Thread`, `TimeZone`, `Calendar`, `Provider`,
  `KeyPair`, and `CyclicBarrier`
- `SQLException` rendering now also includes `sqlState`/`errorCode`
- Custom `TypeWeaver`s can be registered globally via
  `JWeaver.registerTypeWeaver(...)`, so they are used instead of reflective
  expansion for your own types

### Changed
- Sensitive-field detection is now word-based instead of an exact name match:
  names are split at camelCase/snake_case/kebab-case boundaries, so e.g.
  `userPassword`, `access_token`, or `creditCardNumber` are masked, while
  `secretary` or `authorId` are not. Fields of type `byte[]`/`char[]` are
  masked as well. More fields are redacted than before; annotate with
  `@WeaveRedact` for guaranteed masking
- Output is now deterministic: sets and maps without a defined iteration order
  (`HashSet`, `HashMap`, `Set.of`, `Map.of`, ...) are rendered sorted – by
  natural order where possible (strings, numbers, enums), otherwise by their
  rendered form. Previously the order differed between JVM runs. Ordered
  containers (`List`, arrays, `LinkedHashMap`, `TreeMap`, `EnumSet`, ...)
  are unchanged. Unordered containers with more than 1000 non-comparable
  elements are not sorted

### Fixed
- `StringBuilder`/`StringBuffer` are now quoted like `String`
- `Date` subclasses (`java.sql.Date`, `Timestamp`, ...) render under their own
  class name instead of being mislabeled as `Date`
- Fields inherited from superclasses are now included during reflective
  expansion
- A registered `TypeWeaver` now takes precedence over generic `Map`
  rendering for nested values too, not just at the root
- Plain JDK types now fall back to `toString()` instead of `[?]` noise –
  `java.base` doesn't open its packages for reflection by default
- Hardened internals: `JWeaverLogger` no longer pays the cost of rendering
  arguments when the log level is disabled, `Dictionary`'s `TypeWeaver`
  registry is now safe under concurrent registration, and blacklisted map
  values no longer spin up a full reflective weaver just to call
  `toString()`
- `Dictionary`, `FieldExtractor`, and `ExpansionPolicy` now cache their
  per-`Class` results via `ClassValue` instead of a plain map, avoiding a
  classloader leak in applications with dynamic classloading (hot-redeploy,
  OSGi, plugin systems)

## [4.1] - 2026-05-01

### Added
- Safer traversal of object graphs
  - avoids rendering proxies (e.g. Hibernate)
  - skips consumable types such as streams and iterators
- Default mode is now switchable via `JWeaver.switchMode(Mode mode)`

## [4.0] - 2026-04-21

### Added
- Dictionary feature – providing curated `toString()` implementations for common JDK types

### Changed
- Modularized the project structure
  - `jweaver-api` serves as the main API
  - `jweaver-core` contains the implementation of the core API
  - `jweaver-dictionary` contains the dictionary feature
  - `jweaver-reflections` contains the AST construction and rendering
- Reworked construction of the traversable abstract syntax tree (AST)
- All rendering modes now operate on the AST instead of direct reflection

### Removed
- `CARD` and `BULLET` modes

## [3.0] - 2026-01-27

### Added
- Redesign of the API
  - introduced `Mode` - a simple abstraction for each output format
- Support for Java 25
- Automatic redaction of sensitive fields

### Changed
- Renamed `FlatWeaver` to `LinearWeaver`

### Removed
- Configuration options per output format in favor of a zero-decision approach

## [2.0] - 2026-01-10

### Added
- Config to order printed fields alphabetically
- Annotation-based configuration
  - `@WeaveRedact` for redacting fields
  - `@WeaveIgnore` for ignoring fields
  - `@WeaveName` for renaming fields
- New `CardWeaver`

### Changed
- Renamed `DynamicWeaver` to `FlatWeaver`
- Simplified API
  - main entry point with default `Weaver` behind it
  - other weavers are hidden behind a `Internal` static class

## [1.1.0] - 2025-03-01

### Added
- Logging integration with SLF4J via `jweaver-logging`

## [1.0.0] - 2025-02-18

### Added
-  Basic functionality with several output formats
   - `DynamicWeaver` for record-like output
   - `TreeWeaver` and `BulletWeaver` for structured multi-line output
- Several configuration options for each Weaver