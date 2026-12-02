package jetbrains.buildServer.ai.mcp.tests.e2e

import jetbrains.buildServer.ai.mcp.McpIntegrationTestBase
import jetbrains.buildServer.ai.mcp.framework.e2e.FusLogAssertions
import jetbrains.buildServer.ai.mcp.framework.e2e.ScriptRunner
import org.junit.jupiter.api.*
import org.junit.jupiter.api.Assertions.assertNotNull

/**
 * End-to-end tests that run OpenAI Codex inside a Docker container against
 * the TeamCity MCP server.
 *
 * Following the approach from https://jonnyzzz.com/blog/2026/02/21/testing-mcp-server-with-ai-agents/:
 *  - A Docker image with Codex CLI is built once per test class
 *  - A container runs with `sleep infinity`; prompts are executed via `docker exec`
 *  - OPENAI_API_KEY is written to the container filesystem (auth.json) during configure
 *    and also injected via `docker exec -e` at runtime. The container is ephemeral
 *    and force-removed in tearDown.
 *  - NDJSON output (`--json`) is parsed for assertions
 *
 * MCP server is registered via `codex mcp add --url`.
 *
 * Prerequisites:
 *  - Docker daemon running
 *  - OPENAI_API_KEY environment variable or system property set
 *  - TeamCity server running with MCP plugin deployed
 *
 * Run with:
 * ```
 * ./gradlew e2eTest -DOPENAI_API_KEY=sk-...
 * ```
 *
 * Skipped automatically when Docker is unavailable or API key is missing.
 */
@Tag("e2e")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CodexAgentE2eTest : McpIntegrationTestBase() {

    private val scripts = ScriptRunner(ScriptRunner.scriptsDir())

    @BeforeAll
    fun setUp() {
        scripts.runChecked("common.sh", listOf("check-docker"))
        assertNotNull(findApiKey(), "OPENAI_API_KEY not set")

        val dockerfileDir = System.getProperty("user.dir") + "/src/integrationTest/docker/codex-agent"
        println("  Building Docker image $IMAGE_TAG ...")
        scripts.runChecked("codex-agent.sh", listOf("build", dockerfileDir, IMAGE_TAG), timeoutSeconds = 600)

        scripts.runChecked("common.sh", listOf("start", CONTAINER_NAME, IMAGE_TAG))
        scripts.runChecked("codex-agent.sh", listOf("configure", CONTAINER_NAME, serverConfig.mcpUrl, serverConfig.bearerToken, findApiKey()!!))
        println("  Container $CONTAINER_NAME started, MCP configured for ${serverConfig.mcpUrl}")
    }

    @AfterAll
    fun tearDown() {
        scripts.run("common.sh", listOf("stop", CONTAINER_NAME))
        println("  Container $CONTAINER_NAME removed")
    }

    // -------------------------------------------------------------------------
    // Tests
    // -------------------------------------------------------------------------

    @Test
    fun `agent discovers TeamCity MCP tools`() {
        val output = scripts.runWithRetry("codex-agent.sh",
            listOf("run-prompt", CONTAINER_NAME,
                "List all available MCP tools from connected servers. For each tool print exactly one line:\n" +
                    "TOOL: <name> - <description>\n" +
                    "Do not call any of the server tools. Only list them.",
                findApiKey()!!, serverConfig.bearerToken))

        output.dump("tool discovery")
            .assumeExternalApiAvailable("tool discovery")
            .assertExitCode(0, "tool discovery")
            .assertOutputContains("introduce_yourself", "tool listing must include introduce_yourself")
    }

    @Test
    fun `agent calls introduce_yourself tool and gets a response`() {
        val output = scripts.runWithRetry("codex-agent.sh",
            listOf("run-prompt", CONTAINER_NAME,
                "Call the MCP tool named \"introduce_yourself\" exactly once with name \"Codex\".\n" +
                    "Print the tool's text result on a line starting with:\n" +
                    "RESULT: <the text returned by the tool>",
                findApiKey()!!, serverConfig.bearerToken))

        output.dump("tool call")
            .assumeExternalApiAvailable("tool call")
            .assertExitCode(0, "tool call")
            .assertToolCalled("introduce_yourself")
            .assertOutputContains("RESULT:")

        FusLogAssertions.assertNoFusClassLoadingErrors()
//        FusLogAssertions.assertFusEventsLogged(
//            "ai.mcp.session.requested",
//            "ai.mcp.session.started",
//            "ai.mcp.session.message.received",
//            message = "Codex agent FUS events"
//        )
        FusLogAssertions.assertMcpFusEventsLogged(
            "RequestSessionEvent",
            "SessionStartedEvent",
            "ExistingSessionMessageReceivedEvent",
            message = "Codex agent FUS events"
        )
    }

    @Test
    fun `agent can list tools and call one in a single turn`() {
        val output = scripts.runWithRetry("codex-agent.sh",
            listOf("run-prompt", CONTAINER_NAME,
                "1. List all available MCP tools. Print each as: TOOL: <name>\n" +
                    "2. Then call \"introduce_yourself\" tool.\n" +
                    "3. Print the result as: RESULT: <text>",
                findApiKey()!!, serverConfig.bearerToken))

        output.dump("combined prompt")
            .assumeExternalApiAvailable("combined prompt")
            .assertExitCode(0, "combined prompt")
            .assertOutputContains("TOOL:")
            .assertOutputContains("RESULT:")
            .assertToolCalled("introduce_yourself")
    }

    @Test
    fun `agent retrieves server info via REST tool`() {
        val output = scripts.runWithRetry("codex-agent.sh",
            listOf("run-prompt", CONTAINER_NAME,
                "Use the teamcity_rest_get tool to call /app/rest/server with query fields=version,buildNumber.\n" +
                    "Print the result on a line starting with:\n" +
                    "SERVER: version=<version> build=<buildNumber>",
                findApiKey()!!, serverConfig.bearerToken))

        output.dump("rest tool")
            .assumeExternalApiAvailable("rest tool")
            .assertExitCode(0, "rest tool")
            .assertToolCalled("teamcity_rest_get")
            .assertOutputContainsAny(
                "SERVER:", "version",
                message = "agent must report server info retrieved via REST tool"
            )
    }

    @Test
    fun `agent uses pipeline get tool when pipeline support is enabled`() {
        mcpClient().use { client ->
            client.withSession {
                val toolNames = listTools().map { it.name }.toSet()
                Assertions.assertTrue(
                    "teamcity_pipeline_get" in toolNames,
                    "Pipeline tool support must be enabled on this server for this test (tools: $toolNames)"
                )
                ensureSeededPipeline()
            }
        }

        val output = scripts.runWithRetry("codex-agent.sh",
            listOf("run-prompt", CONTAINER_NAME,
                "Use the teamcity_pipeline_get tool to call path /app/pipeline with query parentProjectExtId=$PIPELINE_PARENT_PROJECT_ID.\n" +
                    "Then print one line starting with:\n" +
                    "PIPELINES: <short summary of what was returned>\n" +
                    "The summary must explicitly mention the pipeline named \"" + seededPipelineName + "\" if it is present.\n" +
                    "If the response is a JSON array, include how many pipeline objects it contains.",
                findApiKey()!!, serverConfig.bearerToken))

        output.dump("pipeline tool")
            .assumeExternalApiAvailable("pipeline tool")
            .assertExitCode(0, "pipeline tool")
            .assertToolCalled("teamcity_pipeline_get")
            .assertOutputContains("PIPELINES:")
            .assertOutputContains(seededPipelineName, "agent must report the seeded pipeline name")
    }

    @Test
    fun `agent discovers TeamCity MCP resources`() {
        val output = scripts.runWithRetry("codex-agent.sh",
            listOf("run-prompt", CONTAINER_NAME,
                "You have access to MCP resources (read-only data) in addition to tools. " +
                    "List all MCP resources available to you. " +
                    "For each resource include its URI and name in your response.",
                findApiKey()!!, serverConfig.bearerToken))

        output.dump("resource discovery")
            .assumeExternalApiAvailable("resource discovery")
            .assertExitCode(0, "resource discovery")
            .assertOutputContainsAny(
                "teamcity://", "introduce-yourself", "introduce_yourself",
                "rest-api", "rest_api_guide",
                message = "output must mention at least one resource URI or name"
            )
    }

    @Test
    fun `agent reads introduce_yourself resource`() {
        val output = scripts.runWithRetry("codex-agent.sh",
            listOf("run-prompt", CONTAINER_NAME,
                "You have access to MCP resources. " +
                    "Read the MCP resource with URI \"teamcity://info/introduce-yourself\" " +
                    "and include its full content in your response.",
                findApiKey()!!, serverConfig.bearerToken))

        output.dump("resource read")
            .assumeExternalApiAvailable("resource read")
            .assertExitCode(0, "resource read")
            .assertOutputContainsAny(
                "TeamCity MCP server", "tools and resources", "AI agents",
                message = "output must contain content from the introduce_yourself resource"
            )
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    companion object {
        private const val IMAGE_TAG = "tc-mcp-codex-agent:test"
        private const val CONTAINER_NAME = "tc-mcp-e2e-codex"

        private fun findApiKey(): String? =
            System.getProperty("OPENAI_API_KEY")?.takeIf { it.isNotBlank() }
                ?: System.getenv("OPENAI_API_KEY")?.takeIf { it.isNotBlank() }
    }
}
