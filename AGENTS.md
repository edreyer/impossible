# impossible

Build a small Kotlin library of safe, commonly useful business value types.
Shared types enforce explicit, reusable invariants; consuming applications own
their domain names, policies, authorization decisions, and workflows.

## Domain rules

- Prefer immutable domain data and explicit state transitions.
- Prefer value objects and sealed hierarchies over primitive strings, flags,
  and combinations of nullable fields.
- Use explicit algebraic data types and typed outcomes when absence or failure
  has domain or application meaning. Reserve nullable values for genuinely
  optional data, interop or framework contracts, and private implementation
  details where no meaningful state distinction is lost.
- Treat nullable types as a last resort in state-machine plumbing. Do not use
  `null` to encode control flow when explicit states express the meaning.
- Opt into optionality explicitly with `Factory.optional()` (null stays null,
  everything else is fully validated, blank is never treated as absent). Turn
  nullable boundary input into required domain values with `Factory.required()`
  and a typed missing error, never `!!` or a silent default. When absence has
  meaning, or at least one of several values must be present, use a sealed type
  or Arrow's `Ior` instead of nullable fields.
- Make illegal states unrepresentable where practical. Validate untrusted
  input at boundaries, then construct types that enforce their invariants.
- Represent every expected failure with a precise typed error, including
  validation, parsing, authorization, capability, and operation failures.
  Use exceptions for expected failures only where an external framework
  contract requires them. Confine those exceptions to the adapter and
  translate them back into typed errors at the earliest available boundary.
  Never turn cancellation or unexpected defects into validation failures.
- Validate model-produced structured output deterministically through the same
  construction rules as other untrusted input.
- Handle closed domain states and failures exhaustively.

## Arrow and typed failures

- Prefer named `Raise<Error>` context parameters for functions that compose
  recoverable failures. Return the success type directly:

  ```kotlin
  context(raise: Raise<PositiveInt.Error>)
  fun quantity(raw: Int): PositiveInt = PositiveInt.from(raw)
  ```

- Materialize `Either` with `either { ... }` where callers need to inspect,
  retain, or pass a result as a value.
- Prefer Arrow's idiomatic `ensure`, `raise`, `bind`, and `getOrElse` operations
  when they make control flow clearer. With a named context parameter, use
  `raise.ensure(...)` or `raise.raise(...)` as appropriate.
- Preserve precise error types. Do not introduce artificial shared error
  hierarchies, widen errors to `Any`, or add functional abstractions solely to
  avoid a small explicit `when`. The one exception is the `ValidationError`
  interface: it exists so a boundary (an HTTP handler, a form) can collect and
  describe errors without wrapping each one. Its only member is `describe()`;
  nothing branches on it inside a domain. Every validation error the library defines
  implements it with `override fun describe(): ErrorMessage =
  ErrorMessages.describe(this)`, keeping codes and texts in `ErrorMessages`, and
  joins the agreement check in `ErrorLawsTest`.
- Keep explicit result types required by ports, framework contracts, or
  meaningful domain outcomes. Do not replace closed domain outcomes for style.
- At application boundaries, consume typed results explicitly and translate
  errors into the boundary's closed outcome model where applicable.
- Compose validated types through `ValueFactory<Input, Error, Value>` when the
  factory contract fits. Use `from(value, onError = ...)` to map failures into
  the constructing type's own precise error model.
- Two styles, taught in this order. The short style (`Composite`, `field`, `text`,
  `within`, `ensure(code, text)`, `list`) is for types whose errors only become a message
  or a response; its error is always `Invalid`. The precise style (`validate { }` with the
  type's own sealed error) is for domain code that branches on failures. Do not add a
  third way to declare a field.
- Build composites with precise errors with `validate { }` and named `by` fields
  (`field`, `flatField`, `eachField`, and `field { }` for dependent steps)
  rather than `zipOrAccumulate` or Arrow's `accumulate`. Read field values only in
  the final construction or inside a dependent `field { }` block, which is skipped
  when a field it reads has failed. Do not use Arrow's experimental APIs.
- Composites that boundaries report field by field use the path-aware helpers
  (`fieldAt`, `eachFieldAt`, `flatFieldAt`, `nestedFieldAt`) and raise
  `NonEmptyList<FieldError<Error>>`. Paths come from property names; pass `name`
  only when the wire name differs.
- Every validation error the library defines has a `describe` overload in
  `ErrorMessages` with a stable snake_case `type.error` code. Codes are public API:
  never rename one. Descriptions never quote rejected free text.
- Both serialization modules expose `decodeValidated` with `Raise<DecodingError>`.
  This closed boundary outcome separates text that is not a document from a document
  with failures. Report every failure at its place in the document, in the order the
  type declares its fields. Never include a parser message or input in diagnostics.
- Translate failures at meaningful domain boundaries. Higher layers should
  handle their own closed outcomes and retain lower-level failures as details,
  rather than enumerate a growing library-wide error hierarchy. Reuse an error
  model within a boundary instead of adding a wrapper for every nested value.
- Apply these defaults to new and touched code; do not perform unrelated
  repository-wide conversions.

## Package layout

- Shared construction contracts (`ValueFactory`, the `validate` DSL) live in
  the root package `io.liquidsoftware.impossible`.
- Each value type lives in the domain subpackage it belongs to: `text`,
  `contact`, `numeric`, `money`, `time`, `locale`, `identity`, `web`, `geo`,
  or `collections`.
  Add a new subpackage only when a type fits none of them.
- Keep `internal` helpers in the package of the types that use them.
- Mirror the main package in tests. Cross-cutting composition and factory tests
  stay in the root test package.

## Value type design

- Every module compiles in explicit API mode: mark each declaration `public`,
  `internal` or `private` deliberately, and keep helpers `internal` or `private`
  unless they belong in the public API.
- Keep constructors private when construction requires validation. Every public
  factory and future serialization adapter must preserve the same invariant.
- Prefer value classes for simple wrappers where they fit. Avoid construction,
  copying, or mutation paths that bypass validation.
- Document the exact invariant, accepted boundaries, normalization, and equality
  semantics. Do not silently trim, normalize, clamp, or repair input.
- Keep errors specific to each type. Add distinctions only when they carry
  meaning for callers. An error that keeps rejected text redacts it from `toString`,
  whatever the type: any field can receive a password or an email address by mistake.
- Treat programmer configuration (bounds, ranges, literals) differently from
  untrusted input: take plain Kotlin values such as `IntRange` and `require`
  validity, and use `fromTrusted` only for literals and already validated data.
- Do not model "past" or "future" as stored value types; check relationships to
  the current time through a `Clock` context parameter and store the plain value.
- Every number has a `PositiveX` and a `NonNegativeX`. A `NegativeX`, with negation
  to and from `PositiveX`, exists only where negative amounts are domain values
  (`Decimal`, `Money`). There are no `NonPositive` types.
- A type that wraps one value prints as that value: `toString` returns the text or
  number itself, never `Type(value=...)`. `Secret` is redacted.
- Exact operations are operators (`+`, `-`, `*`). An operation that rounds is a named
  function with an explicit `RoundingMode`.
- Keep operations invariant-preserving. If arithmetic is introduced, handle
  overflow and invalid results explicitly through precise typed failures.
- Do not duplicate Arrow's result types or build a generic validation framework.
- The library is Kotlin Multiplatform. Common code (`src/commonMain`) must not
  use JDK types: use the Kotlin standard library (for example `kotlin.uuid.Uuid`),
  kotlinx-datetime, or the library's own types (`Decimal`, `RoundingMode`).
  Validation must behave identically on every target. JVM-only conversions to
  JDK types belong in `src/jvmMain`. Do not add a dependency without
  confirmation.
- Do not add serialization, framework integrations, arithmetic APIs, or new
  types speculatively.

## Delivery and verification

- Prefer the smallest change that satisfies the request. Preserve unrelated
  user changes and existing architectural boundaries.
- State material assumptions and uncertainties. Ask when a decision changes
  scope, product behavior, or architecture; otherwise complete the authorized
  slice through implementation, relevant verification, and diff review.
- Before installing machine-wide tools or adding or upgrading dependencies,
  obtain explicit user confirmation unless already authorized. Restoring
  declared, pinned dependencies for a build or test does not need confirmation.
- Until 1.0, a breaking change removes the old API outright. Do not keep it with
  `@Deprecated`; add its replacement to the upgrade guide in `docs/` and to the
  changelog.
- Test actual contracts: invalid inputs, valid boundaries, exact preservation,
  value semantics, and typed failure composition. Keep tests deterministic.
- Property tests and the published kotest generators live in the
  `impossible-testing` module (`testing/`). Every new type gets a generator there,
  built through the type's real factory, and joins the relevant law tests
  (`RoundTripLawsTest`, `ParserLawsTest`, and so on). Keep their fixed seed.
- Every new type gets a serializer in `impossible-serialization` (`serialization/`)
  built with `asSerializer`, so decoding runs the real factory; add it to
  `impossibleSerializersModule` when it needs no configuration, and to
  `SerializationLawsTest`. Never decode through `fromTrusted`, never write a
  `Secret`, and never quote rejected input in a serialization error.
- Every new type also gets a Jackson deserializer and serializer in
  `impossible-jackson` (`jackson/`, JVM only) with the same wire form, registered in
  `ImpossibleModule`, and joins `CrossCheckTest`, which compares both modules' JSON.
- Both JSON modules report the same failures for the same document. A case about a
  rejected body goes into the Jackson module's `JsonErrorsTest`, whose `bothFind` decodes
  it with both.
- On Kotlin/JS, `Regex.matches` takes the first match and checks its length without
  backtracking to a longer one. End a validation pattern with `$` when an optional
  or alternative part could match a shorter prefix, as `LanguageTag` does.
- Backticked test names must compile on Kotlin/Native: no `,` `.` `;` `:` `/`
  `<` `>` `[` `]` or `\`. JVM and JS accept them, so only native builds catch it.
- Use `./gradlew allTests` for tests (or `jvmTest` and `jsNodeTest` for a fast
  check) and `./gradlew build` for the complete build. Apple targets need macOS.
  Report failures and checks that could not run; do not claim unverified success.
- Public API changes must be deliberate: `./gradlew checkKotlinAbi` compares the
  compiled API with each module's committed `api/` dumps. Run
  `./gradlew updateKotlinAbi` only for an intended change, commit the dumps with
  it, and never remove or change a published declaration without saying so.
- To add an optional parameter to a published function or constructor, annotate it
  `@IntroducedAt("<next version>")` so the compiler keeps the old signature as a
  hidden overload and callers compiled against the earlier release still link.
- The library is built with the return value checker in full mode: every result is
  must-use. Mark a function `@IgnorableReturnValue` only when dropping its result is
  normal; inside the library, write `val _ = call()` where a result is deliberately
  unused. Keep the consumer minimum at Kotlin 2.4: do not require experimental
  language flags (full value classes, companion blocks), which would mark every
  class pre-release for consumers.
- Run `./gradlew detekt koverVerify` before pushing; CI runs both on every pull
  request. Fix findings rather than suppressing them. When a rule truly does not
  fit, change it in `config/detekt/detekt.yml` with a comment saying why, or
  suppress it at the declaration with a reason. Use `-PdetektAutoCorrect` for
  formatting, and keep line coverage at or above the 90% floor.
- Keep the documentation aligned with the implementation. `README.md` is a start page: keep
  it short, and describe types, rules and errors in `docs/reference.md`.
- Use Context7 for external API behavior or version-specific guidance. Resolve
  the library ID first, query one concept at a time, and reuse verified results.
  If coverage is missing or mismatched, consult official documentation or
  installed sources and disclose remaining uncertainty. Do not use Context7
  for repository behavior or general domain logic established locally.
- When Serena is available, activate this project and read its instructions
  once per session before semantic work. Prefer symbolic navigation for code
  and shell tools for configuration, documentation, and checks. Do not modify
  Serena memories unless explicitly requested.
