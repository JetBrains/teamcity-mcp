package jetbrains.buildServer.ai.mcp.tests.brave

import jetbrains.buildServer.ai.mcp.McpIntegrationTestBase
import jetbrains.buildServer.ai.mcp.framework.BraveModeControl
import jetbrains.buildServer.ai.mcp.framework.TestMcpClient
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

/**
 * Verifies the `personal` parameter of the safe-mode `teamcity_rest_post` against a live server,
 * gated by the `teamcity.ai.mcp.rest.post.allowNonPersonal` internal property.
 *
 * Each test sets the property it needs through [BraveModeControl] and waits until the server
 * applies it (see [setAllowNonPersonal]). Builds are queued on a scratch build configuration;
 * without agents they stay in the queue, and deleting the scratch project in `@AfterAll`
 * removes them.
 *
 * Prerequisites: `TC_DATA_PATH` pointing at the TeamCity data directory. Skipped if unset.
 *
 * These tests change server-wide properties, so the class runs at the end, just before
 * [BraveModeIntegrationTest], and `@AfterAll` restores both properties.
 */
@Order(Int.MAX_VALUE - 1)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class NonPersonalBuildIntegrationTest : McpIntegrationTestBase() {

    private var originalBraveMode: String? = null
    private var originalAllowNonPersonal: String? = null

    @BeforeAll
    fun setUp() {
        BraveModeControl.assumeAvailable()
        originalBraveMode = BraveModeControl.readBraveMode()
        originalAllowNonPersonal = BraveModeControl.readProperty(ALLOW_NON_PERSONAL)
        deleteProject(SCRATCH_PROJECT_ID)
        createProject(SCRATCH_PROJECT_ID)
        createBuildType(SCRATCH_BUILD_TYPE_ID, SCRATCH_PROJECT_ID)
        setBraveMode(false)
    }

    @AfterAll
    fun tearDown() {
        runCatching { deleteProject(SCRATCH_PROJECT_ID) }
        runCatching { BraveModeControl.restoreProperty(ALLOW_NON_PERSONAL, originalAllowNonPersonal) }
        runCatching { BraveModeControl.restoreBraveMode(originalBraveMode) }
        println("  Brave mode restored to $originalBraveMode, $ALLOW_NON_PERSONAL restored to $originalAllowNonPersonal")
    }

    @Test
    fun `build is personal when the parameter is absent`() {
        mcpClient().withSession {
            val result = callTool(REST_POST, queueArguments())

            assertFalse(result.isError, "Queueing a personal build should succeed, got: ${result.content}")
            assertEquals("true", queuedPersonalFlag(result), "The queued build must be personal")
            println("  ✓ build queued without `personal` is personal")
        }
    }

    @Test
    fun `personal false is refused while the property is off`() {
        setAllowNonPersonal(false)
        mcpClient().withSession {
            val queuedBefore = queuedBuildIds()
            val result = callTool(REST_POST, queueArguments() + ("personal" to false))

            assertTrue(result.isError, "personal=false must be refused while the property is off, got: ${result.content}")
            assertTrue(
                result.content.first().text.contains(ALLOW_NON_PERSONAL),
                "The error must name the property, got: ${result.content.first().text}"
            )
            assertEquals(queuedBefore, queuedBuildIds(), "A refused call must not queue a build")
            println("  ✓ personal=false refused: ${result.content.first().text.take(120)}")
        }
    }

    @Test
    fun `personal false queues a regular build while the property is on`() {
        setAllowNonPersonal(true)
        mcpClient().withSession {
            val result = callTool(REST_POST, queueArguments() + ("personal" to false))

            assertFalse(result.isError, "personal=false should queue a build while the property is on, got: ${result.content}")
            assertEquals("false", queuedPersonalFlag(result), "The queued build must not be personal")
            println("  ✓ personal=false queued a regular build")
        }
    }

    private fun queueArguments(): Map<String, Any?> = mapOf(
        "path" to "/app/rest/buildQueue",
        "body" to """{"buildType":{"id":"$SCRATCH_BUILD_TYPE_ID"}}""",
        "fields" to "id,personal"
    )

    /** Returns the `personal` flag of the queued build that TeamCity returned for the POST. */
    private fun queuedPersonalFlag(result: TestMcpClient.ToolResult): String =
        extractBody(result)["personal"]?.jsonPrimitive?.content ?: "false"

    /** Returns the ids of the builds queued on the scratch build configuration. */
    private fun TestMcpClient.McpSession.queuedBuildIds(): Set<String> {
        val read = callTool(REST_GET, mapOf(
            "path" to "/app/rest/buildQueue",
            "query" to "locator=buildType:(id:$SCRATCH_BUILD_TYPE_ID)&fields=build(id)"
        ))
        assertFalse(read.isError, "Listing the build queue should succeed, got: ${read.content}")
        return extractBody(read)["build"]?.jsonArray
            ?.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.content }
            ?.toSet()
            ?: emptySet()
    }

    /**
     * Sets [ALLOW_NON_PERSONAL] and waits until the server applies it. The probe queues
     * `personal=false` on a build configuration that does not exist: while the property is
     * off the tool refuses it and names the property, while it is on TeamCity rejects the
     * unknown build configuration. Neither case queues a build.
     */
    private fun setAllowNonPersonal(enabled: Boolean) {
        if (BraveModeControl.readProperty(ALLOW_NON_PERSONAL) != enabled.toString()) {
            BraveModeControl.setProperty(ALLOW_NON_PERSONAL, enabled.toString())
        }
        val deadline = System.currentTimeMillis() + 30_000
        mcpClient().use { client ->
            client.withSession {
                while (true) {
                    val probe = callTool(REST_POST, mapOf(
                        "path" to "/app/rest/buildQueue",
                        "body" to """{"buildType":{"id":"$MISSING_BUILD_TYPE_ID"}}""",
                        "personal" to false
                    ))
                    val refusedByProperty = probe.isError && probe.content.first().text.contains(ALLOW_NON_PERSONAL)
                    if (refusedByProperty != enabled) return@withSession
                    if (System.currentTimeMillis() > deadline) {
                        throw AssertionError(
                            "$ALLOW_NON_PERSONAL=$enabled was not applied within 30s. " +
                                "Check that TC is reloading internal.properties from TC_DATA_PATH."
                        )
                    }
                    Thread.sleep(1000)
                }
            }
        }
    }

    companion object {
        // Tool names and property names are spelled out, as in the other integration tests.
        private const val REST_GET = "teamcity_rest_get"
        private const val REST_POST = "teamcity_rest_post"
        private const val ALLOW_NON_PERSONAL = "teamcity.ai.mcp.rest.post.allowNonPersonal"

        private const val SCRATCH_PROJECT_ID = "NonPersonalScratch"
        private const val SCRATCH_BUILD_TYPE_ID = "NonPersonalScratch_Build"
        private const val MISSING_BUILD_TYPE_ID = "NonPersonalScratch_Missing"
    }
}
