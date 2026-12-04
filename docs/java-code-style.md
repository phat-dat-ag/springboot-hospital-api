# Java Spring Boot — Strict Code Style & Formatting Rules (R01–R19)

## Purpose and scope

This Spring Boot service targets Java 17 in Maven and runs on Java 21 in
Docker. Follow the rules below for every Java file
created or modified, including production code, tests, configuration, security,
controllers, services, repositories, filters, and utilities. These rules are
mandatory, not optional suggestions.

Produce clean, consistent, professional, highly readable Java optimized for
IntelliJ IDEA on an approximately 15-inch laptop.

- Follow the rules during implementation, not only during final cleanup.
- Prioritize readability over minimizing the number of lines.
- Avoid horizontally dense expressions, excessive nesting, and unnecessary
  formatting complexity.
- Preserve business logic, security behavior, API contracts, test expectations,
  and existing architecture.
- Do not introduce unrelated refactoring solely for formatting preferences.
- Apply formatting consistently to Java code you touch. Avoid unrelated
  repository-wide reformatting unless explicitly requested.
- If a rule conflicts with Java syntax, compilation, or required behavior,
  preserve correctness and use the closest readable formatting.

These principles apply to Spring Security and `SecurityFilterChain`, `@Bean`
methods, Spring MVC controllers, Spring Data repositories, Spring Boot
configuration, HTTP clients, Micrometer and observability configuration, JUnit,
Mockito, and integration tests. They do not require changing project architecture
or adopting a different framework.

## R01 — One Statement Per Line

Never place multiple Java statements on the same line.

Incorrect:

```java
config.setPort(8080); config.setEnabled(true);
```

Correct:

```java
config.setPort(8080);
config.setEnabled(true);
```

## R02 — Separate Annotations and Declarations

Place annotations on separate lines before the declaration they annotate.
For multiple annotations, use one annotation per line.

Incorrect:

```java
@Test void shouldReturnSuccess() {
}
```

Correct:

```java
@Test
void shouldReturnSuccess() {
}
```

## R03 — Mandatory Braces

Always use braces for control-flow statements, including single-statement
bodies. Applies to `if`, `else`, `for`, `while`, `do-while`, and similar
constructs.

Incorrect:

```java
if (enabled) return;
```

Correct:

```java
if (enabled) {
    return;
}
```

## R04 — Strict Line Length Policy

Optimize code for an approximately 15-inch laptop screen.

- **80 characters:** Preferred target for ordinary Java lines.
- **100 characters:** Normal hard maximum.
- **120 characters:** Exceptional maximum, only when unavoidable.

Exceptions may include:

- Package declarations.
- Import declarations.
- Unsplittable identifiers.
- String literals that cannot safely be split.

Additional requirements:

- Prefer breaking long expressions at logical boundaries.
- Do not shorten meaningful names merely to satisfy line length.
- Do not compress complex expressions just because they fit within 100 characters.
- Avoid horizontal scrolling whenever reasonably possible.
- Prefer readable line breaks over horizontal compression.
- Do not introduce excessive line breaks for simple, readable expressions.

## R05 — No Wildcard Imports

Never use wildcard imports, including static imports. Import only the classes
and static methods actually used.

Incorrect:

```java
import java.util.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
```

Correct:

```java
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
```

## R06 — Logical Code Grouping

Organize statements into logical sections. Typical sections include:

- Variable and dependency initialization.
- Mock or configuration setup.
- Business operations.
- Validation and assertions.
- Resource cleanup.
- Return statements.

Use a blank line between distinct method steps. Keep a lookup, its filters,
and its error mapping together. Wrap long chains and argument lists at
meaningful boundaries. For a multiline ternary, put `?` and `:` on separate
continuation lines at the same indentation. Preserve statement order and
control flow when formatting. Avoid unnecessary comments when the structure
is self-explanatory, including redundant `// Arrange`, `// Act`, and `// Assert`.

Before

```java
UUID actor = resolveActor(authentication);
var profile = write ? profiles.findForUpdate(actor) : profiles.find(actor);
var eligible = profile.filter(Profile::isActive).orElseThrow();
return new Scope(actor, eligible);
```

After

```java
UUID actor = resolveActor(authentication);

var profile = write
        ? profiles.findForUpdate(actor)
        : profiles.find(actor);
var eligible = profile
        .filter(Profile::isActive)
        .orElseThrow();

return new Scope(actor, eligible);
```

## R07 — Descriptive Naming

Use meaningful, readable names for classes, methods, fields, parameters,
variables, and constants. Test method names should clearly describe the behavior
being verified.

Avoid:

- Unnecessary abbreviations.
- Ambiguous names.
- Redundant words.
- Extremely long identifiers when a shorter, equally clear name is available.
- Names describing implementation details instead of the behavior under test.

Do not rename existing public APIs or externally referenced methods solely for
formatting.

## R08 — Named Constants

Use named constants for meaningful configuration values, limits, timeouts,
intervals, and repeated values.

```java
private static final int MAX_POOL_SIZE = 2;
private static final int MAX_REFRESH_ATTEMPTS = 150;
private static final int REFRESH_INTERVAL_MS = 10;
```

Do not automatically extract every numeric literal. Use constants when they
improve clarity, reuse, or maintainability.

## R09 — Readable Method Chaining

Keep simple, short method chains compact. Break long or complex chains into
readable lines. Prefer significant chained operations on separate lines, with
the dot at the beginning of continuation lines.

```java
double total = registry.find("app.security.events")
        .counters()
        .stream()
        .mapToDouble(counter -> counter.count())
        .sum();
```

Avoid unnecessary vertical expansion of trivial method chains. R19 takes
precedence when an expression is horizontally dense despite remaining within
the line-length limit.

## R10 — Never Compress Code

Never compress multiple operations onto one line to reduce line count. Apply
this rule to control-flow blocks, resource management, configuration, and tests.

Incorrect:

```java
try { process(); } finally { cleanup(); }
```

Correct:

```java
try {
    process();
} finally {
    cleanup();
}
```

## R11 — Import Organization

Organize imports into consistent, clearly separated groups. Preferred grouping:

1. Project-specific imports.
2. Framework and third-party imports.
3. Java and Jakarta imports.
4. Static imports.

Requirements:

- Never use wildcard imports.
- Keep imports from the same package or library together.
- Sort imports alphabetically within groups.
- Separate major groups with one blank line.
- Remove unused imports.
- Keep static imports in their own group.
- Follow an existing project-wide import order if already established, while
  preserving explicit imports.

## R12 — No Fully Qualified Class Names Inside Java Code

Do not write fully qualified class names directly inside fields, parameters,
return types, constructors, annotations, local variables, or method bodies.

Incorrect:

```java
private com.hospitalmanagement.hospital.metrics.SecurityMetrics securityMetrics;

@org.springframework.beans.factory.annotation.Autowired(required = false)
public void setSecurityMetrics(
        com.hospitalmanagement.hospital.metrics.SecurityMetrics metrics
) {
    this.securityMetrics = metrics;
}
```

Correct imports:

```java
import com.hospitalmanagement.hospital.metrics.SecurityMetrics;
import org.springframework.beans.factory.annotation.Autowired;
```

Correct implementation:

```java
private SecurityMetrics securityMetrics;

@Autowired(required = false)
public void setSecurityMetrics(SecurityMetrics metrics) {
    this.securityMetrics = metrics;
}
```

Exceptions:

- Types from `java.lang` do not require imports.
- Types in the same package do not require imports.
- Fully qualified names are permitted only when necessary to resolve unavoidable
  naming conflicts.

## R13 — Vertical Spacing and Indentation

Use consistent indentation and spacing.

- Use 4 spaces per indentation level.
- Never use tabs.
- Insert one space after commas.
- Insert spaces around binary operators.
- Insert one blank line between imports and the class declaration.
- Separate distinct logical sections with blank lines.
- Avoid unnecessary consecutive blank lines.
- Do not separate closely related statements without reason.
- Remove trailing whitespace.
- End Java source files with a newline.

Incorrect:

```java
metrics.completed("POST","/auth/login",false,401);
metrics.completed("GET","/admin/users",false,403);
assertThat(registry.getMeters()).hasSize(7);
```

Correct:

```java
metrics.completed("POST", "/auth/login", false, 401);
metrics.completed("GET", "/admin/users", false, 403);

assertThat(registry.getMeters()).hasSize(7);
```

## R14 — Method Arguments, Parameters, and Annotations

### A. Method invocations

When method calls contain many arguments, are horizontally dense, or exceed the
preferred line length, put each argument on a separate line. Place the closing
parenthesis on its own line for multiline argument lists. Keep short, simple
calls compact.

Incorrect:

```java
return MeterFilter.maximumAllowableTags("http.server.requests", "uri", 100, MeterFilter.deny());
```

Correct:

```java
return MeterFilter.maximumAllowableTags(
        "http.server.requests",
        "uri",
        100,
        MeterFilter.deny()
);
```

### B. Method declarations

When declarations require multiline parameters:

- Place each parameter on its own line.
- Use consistent indentation.
- Place the closing `)` on a separate line.
- Keep short declarations on one line when readable.

```java
SecurityFilterChain metricsSecurity(
        HttpSecurity http,
        ObjectProvider<Connector> connectors
) throws Exception {
    // Implementation
}
```

### C. Annotated parameters

For multiline method or constructor parameters:

- Place each annotation on its own line.
- Place the parameter type and name on a separate line.
- Insert one blank line between parameter groups.
- Never insert a blank line between an annotation and its associated parameter.
- Keep multiple annotations for the same parameter together.

```java
@Bean
MeterRegistryCustomizer<MeterRegistry> metricsIdentity(
        @Value("${spring.application.name}")
        String service,

        @Value("${app.deployment-environment:development}")
        String environment,

        @Value("${app.version:unknown}")
        String version
) {
    // Implementation
}
```

Apply similar formatting to long constructor invocations and annotation argument
lists.

## R15 — Control Flow Block Formatting

Always put control-flow bodies on subsequent lines.

Incorrect:

```java
if (metrics != null) metrics.completed(method(), route, internal, status);
```

Correct:

```java
if (metrics != null) {
    metrics.completed(
            method(),
            route,
            internal,
            status
    );
}
```

Requirements:

- Always use braces.
- Never place the body on the same line as the condition.
- Place closing braces on separate lines.
- Use consistent indentation.
- Apply R14 when statements inside the block have long argument lists.

## R16 — Boolean Expressions and Condition Formatting

For multiline boolean expressions:

- Put each logical condition on a separate line.
- Place `&&` and `||` at the beginning of continuation lines.
- Align conditions consistently.
- For multiline `if`, `else if`, and `while` conditions, place the closing `)` on
  its own line.
- Keep short, simple conditions on one line.
- Use parentheses when needed to clarify logical grouping.
- Preserve operator precedence and short-circuit behavior.

Boolean assignment:

```java
boolean health = path.equals("/actuator/health")
        || path.startsWith("/actuator/health/")
        || path.equals("/actuator/prometheus");
```

Multiline `if`:

```java
if (request.isSecure()
        && user.isActive()
        && user.hasPermission("ADMIN")
) {
    processRequest();
}
```

Do not write the closing `)` on the same line as the final condition when the
condition spans multiple lines.

## R17 — Logical Block Separation

Use blank lines to visually distinguish different operations inside a method.

```java
Connector connector = new Connector(
        TomcatServletWebServerFactory.DEFAULT_PROTOCOL
);

connector.setPort(port);
connector.setProperty("address", "0.0.0.0");
connector.setProperty("maxThreads", "8");
connector.setProperty("maxConnections", "32");
connector.setProperty("acceptCount", "16");
connector.setProperty("connectionTimeout", "5000");

return connector;
```

Requirements:

- Separate initialization from configuration when they represent distinct steps.
- Separate completed operations from final return statements.
- Keep related configuration calls together.
- Use one blank line between logical groups by default.
- Avoid arbitrary or excessive blank lines.

## R18 — Long Method and Class Declarations

### A. Long method declarations

When a method declaration is too long:

- Prefer keeping the return type and method name together.
- Break the parameter list into multiple lines.
- Place each parameter on its own line.
- Put the closing `)` on a separate line.
- Keep `throws` on the same line as the closing `)` whenever possible.
- Do not separate return type and method name unless unavoidable.

```java
@Bean
@ConditionalOnProperty(
        name = "app.metrics.listener.enabled",
        havingValue = "true"
)
WebServerFactoryCustomizer<TomcatServletWebServerFactory> metricsListener(
        Connector metricsConnector
) {
    return factory -> factory.addAdditionalConnectors(metricsConnector);
}
```

With `throws`:

```java
SecurityFilterChain metricsSecurity(
        HttpSecurity http,
        ObjectProvider<Connector> connectors
) throws Exception {
    // Implementation
}
```

### B. Long class declarations

Break long `extends` and `implements` declarations into readable lines.

```java
public class SecurityMetricsConfiguration
        extends AbstractMetricsConfiguration
        implements WebMvcConfigurer, ApplicationContextAware {

    // Implementation
}
```

Use additional continuation lines when needed to satisfy R04. Avoid excessively
long class names and unnecessary inheritance or interfaces.

## R19 — Strict Horizontal Readability and Expression Wrapping

This rule is especially important and takes precedence over compact formatting
preferences. Do not treat the 100-character limit as permission to write dense,
difficult-to-read expressions.

### A. Strict horizontal limits

- Target 80 characters per line.
- Treat 100 characters as the normal hard maximum.
- Allow up to 120 characters only when genuinely unavoidable.
- Prefer readable multiline formatting over horizontal compression.
- Do not use excessively short names merely to fit code onto one line.
- Avoid horizontally dense Java expressions even below 100 characters.

### B. Fluent method chains

When a chain contains multiple significant operations:

- Prefer one significant operation per line.
- Place dots at the beginning of continuation lines.
- Keep nested callbacks visually separated.
- Avoid compressing several configuration steps into one expression.
- Keep simple, short chains compact.

Incorrect:

```java
@Bean
SecurityFilterChain security(HttpSecurity http) throws Exception {
    return http.authorizeHttpRequests(requests -> requests.anyRequest().permitAll()).build();
}
```

Correct:

```java
@Bean
SecurityFilterChain security(HttpSecurity http) throws Exception {
    return http
            .authorizeHttpRequests(requests ->
                    requests.anyRequest().permitAll()
            )
            .build();
}
```

This is a formatting example, not a requirement to change authorization policy.

### C. Lambda expressions

- Break long or nested lambda expressions into readable lines.
- Prefer expression lambdas for simple single-expression behavior.
- Use block lambdas when multiple statements are required.
- Do not introduce unnecessary braces.
- Preserve return behavior and functional interface compatibility.
- Avoid deeply nested lambda chains on a single line.

### D. Spring Boot configuration

Pay special attention to:

- Spring Security configuration.
- Fluent builder APIs.
- Stream pipelines.
- HTTP client configuration.
- Micrometer metrics configuration.
- Spring Boot dependency configuration.
- Nested callbacks and lambda expressions.
- Long validation and assertion chains.

Format these constructs so that each significant operation is easy to identify.
Formatting examples do not authorize dependency or runtime behavior changes.

### E. Readability over line count

Prefer readable vertical structure over minimizing the number of lines. However:

- Do not split every trivial method call.
- Do not create excessive vertical whitespace.
- Do not make simple expressions unnecessarily verbose.
- Do not change program behavior solely to improve formatting.
- Preserve Java semantics.

## R20 — Deliberate Visibility

Declare visibility explicitly on handwritten methods and constructors and
on fields outside the JPA convention in R21. Use `private` for class-only
helpers and fields. Use `public` for intended service, repository, and store
operations called by collaborators, including callers in the same package.
Choose `protected` for an inheritance contract, such as a fixture member
used by subclasses or a JPA constructor that supports proxies. Make the
signature types accessible to the method's intended callers. Expose only
the types those callers need.

Retain package access only for a documented boundary or framework
convention. Document the reason next to the declaration or for the group
in the style guide. Check Spring factory methods, transaction and security
proxies, and reflection-based discovery before changing visibility.
Interface members, record components, enum constructors, parameters, and
local variables follow Java's visibility rules. Avoid redundant modifiers.

```java
@Service
class AncillaryWorkService {
    private final AncillaryOrderStore orderStore;

    public AncillaryWorkService(AncillaryOrderStore orderStore) {
        this.orderStore = orderStore;
    }
}
```

Current package-access exceptions in Hospital are:

- Spring bean factories in `MetricsConfiguration`,
  `MetricsEndpointConfiguration`, `TracingConfiguration`, and nested test
  configurations are container entry points. Their package access keeps
  them out of the application-facing Java API and supports Spring proxying.
- `IntakeDtos` keeps its enum-to-database conversions and reception category
  compatibility check within intake. `AncillaryOrderStore.instant` is a
  shared JDBC mapping helper within ancillary persistence.
- `InternalSigningKeyProvider.getActiveSigningKey` and its `SigningKey`
  record are limited to the internal JWT signing package because they expose
  private signing material. The three-argument `InternalJwtTokenService`
  constructor is the package's test seam for a deterministic signing clock.
- JUnit test and lifecycle methods, parameter sources, and `@TempDir` fields
  follow the test framework's package-access convention. Test-only MVC
  probes and `@DynamicPropertySource` callbacks are framework entry points
  kept inside their test fixtures.

## R21 — JPA Entity Field Annotations

Every `@Entity` declares both Lombok annotations. Import `lombok.AccessLevel`
and the two annotations from `lombok.experimental`.

```java
@Entity
@FieldNameConstants(innerTypeName = "Fields", level = AccessLevel.PUBLIC)
@FieldDefaults(level = AccessLevel.PRIVATE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Doctor {
    @Id
    UUID id;
}
```

Omit explicit `private` on ordinary entity instance fields that receive
private visibility from `@FieldDefaults`. Declare visibility deliberately
on the entity type and its handwritten methods and constructors. Review
static fields and intentional field visibility exceptions separately.
Keep the JPA access strategy, mappings, constructor contracts, effective
field visibility, and proxy behavior.
A mapped superclass without `@Entity` follows its own existing contract.
Review any existing `Fields` type or reflection-sensitive member before
changing it. Use generated constants where the Java attribute name is the
intended contract. Database columns and JSON fields may use different names.

## R22 — One Record Component Per Line

For every record with components, put the opening parenthesis on the
declaration line. Put each component on its own line and align the closing
parenthesis with the declaration. Apply the same format to top-level, nested,
and local records, including single-component records. Treat each component
and its annotations as a block. Place annotations on separate lines directly
above their component. Put exactly one blank line between adjacent blocks.
The first block starts on the next line after the opening parenthesis, and the
closing parenthesis follows the last block on the next line. Configure any
formatter to preserve this layout.

Before

```java
record RatePeriod(
        @NotNull
        UUID id,
        LocalDate start,
        LocalDate end
) {
}
```

After

```java
record RatePeriod(
        @NotNull
        UUID id,

        LocalDate start,

        LocalDate end
) {
}
```

## R23 — Name Injected Services and Repositories by Type

Name an injected service or repository field and its constructor parameter
after the declared type in lower camel case. Keep the type suffix and use
the declared interface name for an interface. Apply the same rule to
existing service and persistence components with names such as
`ExaminationPricing` and `IntakeStore`. If two dependencies have the same
type, distinguish the roles while retaining the suffix. Check qualifiers,
bean names, test overrides, and reflective references before renaming.

```java
private final RoomCareService roomCareService;
private final PatientRepository patientRepository;
private final PatientRepository archivePatientRepository;
private final IntakeStore intakeStore;
```

## R24 — Organize Packages by Capability

Keep related controllers, models, services, and persistence near their
business capability. Split into narrower layers when several classes justify
the boundary. For example, outpatient intake, room care, and ancillary work
have separate capability packages. Shared visit locking, ticket transitions,
cashier assignment checks, and audit operations have explicit owners.
Keep class-only helpers private and preserve documented package boundaries.
Expose deliberate collaborator operations as described in R20. Keep tests with their feature
where practical. Cross-capability integration tests may live with the shared
workflow fixture.

When moving a type, check its qualified references in Java, resources, and
documentation. Verify Spring and JPA scanning, default and qualified bean
selection, validation and Jackson contracts, and transaction and security
proxies. Reuse existing service and persistence responsibilities.

## HTTP API Documentation Checklist

Every endpoint addition, change, or removal includes this documentation work
in the same change:

1. Update the feature documentation in `config/openapi` by HTTP method and
   full path. Keep operation summaries and response descriptions concise.
   Keep route, request, validation, and security metadata with the binding
   that Spring reads to generate the structural contract. Reuse shared
   responses only when their status, body, and meaning apply. Preserve
   operation IDs where possible.
2. Update the authoritative feature guide and the [API index](API-INDEX.md)
   when navigation or workflow changes. Link to generated schemas where
   practical. Keep multi-step walkthroughs in the feature guide.
3. Document required and optional inputs, defaults, outputs, role and resource
   permissions, side effects, stable business errors, and relevant replay,
   revision, pagination, or concurrency behavior.
4. Add or update a synthetic example where it clarifies integration. Use the
   actual envelope, field names, wire values, and status codes.
5. Fetch the generated specification from Hospital and compare it with the
   actual routes and runtime contract. Check schema and response references,
   links, and examples. Correct stale guidance and record any check that
   could not run.

## Mandatory Final Self-Review

Before completing any coding task, inspect every Java file created or modified.
Verify all of the following:

1. No wildcard imports.
2. No unnecessary fully qualified class names inside Java code.
3. No multiple statements compressed onto one line.
4. All control-flow bodies use braces and proper line breaks.
5. Long method invocations use readable argument formatting.
6. Long method declarations have properly formatted parameters.
7. Annotated parameters have separate annotation and declaration lines.
8. Multiline boolean conditions have leading `&&`/`||` operators and properly
   placed closing parentheses.
9. Long method declarations and `throws` clauses follow R18.
10. Long class declarations are formatted consistently.
11. Logical code groups are separated by appropriate blank lines.
12. Indentation uses 4 spaces, with no tabs or trailing whitespace.
13. Ordinary Java code stays within 100 characters per line.
14. Lines exceeding 100 characters are justified by unavoidable constraints.
15. Lines exceeding 120 characters are avoided unless genuinely unsplittable.
16. Fluent APIs and nested lambdas are not horizontally compressed.
17. Imports are explicit, grouped, and consistently ordered.
18. Formatting is readable without unnecessary vertical expansion.
19. Business logic, security behavior, public API contracts, and test expectations
    remain unchanged by formatting.
20. Visibility is intentional and each JPA entity has the required annotations.
21. Record components and service or repository dependency names follow R22
    and R23.
22. Package moves preserve binding, discovery, mappings, and runtime behavior.

If formatting checks, compilation, or tests are available and appropriate,
execute them. Do not claim any verification passed unless actually executed.
Avoid unrelated repository-wide reformatting unless explicitly requested.

## Final Instruction

Apply R01–R19 strictly throughout implementation. Write clean, readable,
consistently formatted code optimized for reviewing and debugging on a 15-inch
laptop in IntelliJ IDEA. Prioritize:

1. Correctness.
2. Readability.
3. Consistency.
4. Maintainability.
5. Minimal horizontal scrolling.

Do not sacrifice readability to reduce the number of lines.
