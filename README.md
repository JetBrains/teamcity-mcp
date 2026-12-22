# TeamCity MCP Plugin

A [TeamCity](https://www.jetbrains.com/teamcity/) plugin that turns a TeamCity
server into a [Model Context Protocol](https://modelcontextprotocol.io) (MCP)
server, so AI agents — Claude, Junie, Gemini, OpenAI Codex, and any other
MCP-compatible client — can read build state, inspect logs, run REST API calls,
and manage pipelines on your behalf.

The plugin exposes a `streamable-http` MCP endpoint at
`https://<your-teamcity>/app/mcp` on the TeamCity server. It implements MCP
protocol version `2025-11-25` and also accepts `2025-06-18`.

## MCP capabilities

The plugin exposes the following capabilities to connected AI agents over MCP:

- **REST API access** — `teamcity_rest_get`, `teamcity_rest_post`,
  `teamcity_rest_put`, `teamcity_rest_delete` tools wrap the full
  [TeamCity REST API](https://www.jetbrains.com/help/teamcity/rest/teamcity-rest-api-documentation.html).
- **Build logs** — `teamcity_build_log` tool retrieves and paginates build logs.
- **Pipeline management** — read, create, and delete TeamCity pipelines.
- **Operation modes**:
  - **Brave (default)** — full read/write access, including DELETE and arbitrary POST.
  - **Safe** — read-only and curated, safe-by-default write paths; set
    `teamcity.ai.mcp.braveMode.enabled=false` to enable this mode.
- **Auth-aware** — supports TeamCity bearer tokens and 2FA-equipped accounts.

## Requirements

- TeamCity server 2026.1 or later.
- JDK 17+ on the TeamCity server (the plugin runs in TeamCity's JVM).
- An MCP-compatible client (Claude Code, Junie, the official MCP CLI, etc.).

## Installation

1. Check [Releases](https://github.com/JetBrains/teamcity-mcp/releases) for
   a compatible `mcp.zip`. If one is listed, download it. To build your own
   zip, check the [source build prerequisites](#building-from-source) first.
2. In TeamCity, go to **Administration → Plugins → Upload plugin zip** and
   upload `mcp.zip`.
3. Enable the plugin and restart the TeamCity server (the plugin descriptor
   declares `allow-runtime-reload="true"`, but a restart is recommended on
   first install).
4. Verify by visiting `https://<your-teamcity>/app/mcp` — you should see an
   MCP transport response.

## Configuration

Configuration is done via TeamCity internal properties
(`<DATA_DIR>/config/internal.properties`):

| Property | Default | Description |
| --- |---------| --- |
| `teamcity.ai.mcp.enabled` | `true`  | Master switch for the MCP server. |
| `teamcity.ai.mcp.braveMode.enabled` | `true` | Enable modifying operations (PUT, DELETE, arbitrary POST). |
| `teamcity.ai.mcp.pipeline.enabled` | `true`  | Enable pipeline tools. |

## Connecting an AI agent

The MCP endpoint is `https://<your-teamcity>/app/mcp` and requires a TeamCity
bearer token in the `Authorization: Bearer <token>` header. Generate a token
under **Profile → Access Tokens** in TeamCity.

### Claude Code

```bash
claude mcp add --transport http teamcity \
  https://teamcity.example.com/app/mcp \
  --header "Authorization: Bearer <your-token>"
```

### Other MCP clients

The endpoint speaks the standard MCP `streamable-http` transport, so any
compliant client works. Point it at `/app/mcp` and supply the bearer token.

## Building from source

The build defaults to JDK 21 and requires TeamCity SDK artifacts, including
internal modules. See [Building the plugin](CONTRIBUTING.md#building-the-plugin)
for the repository credentials or local Maven repository setup.

```bash
./gradlew serverPlugin
```

The plugin zip lands in `build/distributions/mcp.zip`.

To run the full integration + e2e suite against a fresh TeamCity instance:

```bash
TC_DIST=~/Downloads/TeamCity-2026.1.tar.gz ./run_integration_tests.sh
```

## Contributing

We welcome contributions — bug reports, feature requests, questions, and pull
requests are all tracked on the
[GitHub issue tracker](https://github.com/JetBrains/teamcity-mcp/issues).
See [CONTRIBUTING.md](CONTRIBUTING.md) for development setup and the PR
process, and [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md) for community standards.
