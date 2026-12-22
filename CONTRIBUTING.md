# Contributing to TeamCity MCP Plugin

Thanks for your interest in contributing! This document covers everything you
need to get a working dev environment and land a change.

## Reporting bugs, requesting features, and asking questions

- Open an issue on the
  [GitHub issue tracker](https://github.com/JetBrains/teamcity-mcp/issues) —
  bug reports, feature requests, and general "how do I…" questions all belong
  here.
- For bugs: include TeamCity version, plugin version, MCP client (Claude/
  Junie/…), the request that failed, and any relevant log output from
  `<DATA_DIR>/logs/teamcity-server.log`.

## Development setup

### Prerequisites

- JDK 21 (the build also accepts a `jdkVersion` Gradle property if you need a
  different toolchain).
- Git.
- A copy of TeamCity 2026.1+ for running integration tests
  ([download](https://www.jetbrains.com/teamcity/download/)).

### Building the plugin

Both compilation and unit tests require Gradle to resolve these TeamCity
modules at the same version (default `2026.3-SNAPSHOT`):

- `org.jetbrains.teamcity:server-web-api`
- `org.jetbrains.teamcity.internal:server`
- `org.jetbrains.teamcity.internal:web`
- `org.jetbrains.teamcity.internal:fus-events-model`

If you have access to `https://packages.jetbrains.team/maven/p/tc/maven`,
configure the default repository credentials in your user Gradle properties:

```properties
# ~/.gradle/gradle.properties  (NEVER check this in)
spaceUsername=your-username
spacePassword=your-personal-token
```

```bash
./gradlew serverPlugin
```

Alternatively, point Gradle at a local Maven repository containing the
required artifacts and metadata:

```bash
./gradlew serverPlugin -PTC_LOCAL_REPO_ABS=/absolute/path/to/local/maven/repo
```

`TC_LOCAL_REPO_ABS` takes precedence over `TC_LOCAL_REPO`. Either replaces
only the first repository. For each setting, Gradle project properties take
precedence over JVM system properties, then environment variables.

If Gradle reports `Username must not be null!` for the TeamCity repository,
check that Gradle can read your credentials or that it picked up your local
repository path. If it reports missing modules, check the selected repository
and version. Removing the first repository leaves the same dependencies to resolve.
Use `-PteamcityVersion=...` only if you have a compatible set of artifacts
at that version. A TeamCity server distribution for integration tests does
not configure a Maven repository.

The plugin zip is written to `build/distributions/mcp.zip`.

### Running tests

**Unit tests** (same SDK setup, no running TeamCity server required):

```bash
./gradlew test
```

**Integration tests** (require a running TeamCity server with the plugin
installed). Run only the integration suite against an already-running server
— no API keys needed:

```bash
./gradlew integrationTest \
  -DTC_SERVER_URL=http://localhost:8111 \
  -DTC_SERVER_TOKEN=eyJ... \
  -DTC_HOME=/path/to/teamcity-home
```

**End-to-end tests** (drive real AI agents in Docker — require provider API
keys). Each agent's e2e test asserts its key is present (`ANTHROPIC_API_KEY`,
`OPENAI_API_KEY`, `GEMINI_API_KEY`, `JUNIE_API_KEY`) and fails the test
otherwise — supply only the keys for the agents you want to exercise and the
others will fail with a clear "<KEY> not set" message that you can ignore:

```bash
./gradlew e2eTest \
  -DTC_SERVER_URL=http://localhost:8111 \
  -DTC_SERVER_TOKEN=eyJ... \
  -DTC_HOME=/path/to/teamcity-home \
  -DANTHROPIC_API_KEY=sk-ant-... \
  -DOPENAI_API_KEY=sk-...
```

E2E tests are slow and external-network-dependent; they're excluded from the
`integrationTest` task and only run when you explicitly invoke `e2eTest`.

**Full lifecycle** (build plugin, start a fresh server from a TC distribution
archive, run **both** integration **and** e2e tests, tear down). This path
always runs `e2eTest` after `integrationTest`, so without agent keys the e2e
phase will fail; that's expected and the integration results are still
reported:

```bash
TC_DIST=~/Downloads/TeamCity-2026.1.tar.gz \
ANTHROPIC_API_KEY=sk-ant-... \
OPENAI_API_KEY=sk-... \
./run_integration_tests.sh
```

### IDE setup

The project is a standard Gradle Kotlin project — open `build.gradle.kts` in
IntelliJ IDEA and let it import. The `idea` plugin is applied, so module
configuration should be automatic.
