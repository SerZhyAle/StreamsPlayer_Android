package com.sza.streamsplayer.domain.remotecontrol

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Keeps `docs/cli-commands.json` equal to the rendering of the handlers' own specs; never edited by hand. */
class RemoteVerbManifestTest {

    @Test
    fun `the committed manifest is exactly what the generator produces`() {
        val rendered = RemoteVerbManifestGenerator.render()
        File("build/remote-verbs").mkdirs()
        File("build/remote-verbs/cli-commands.json").writeText(rendered)

        val committed = File(COMMITTED)
        assertTrue("missing $COMMITTED - copy build/remote-verbs/cli-commands.json after a first run", committed.isFile)
        assertEquals(rendered, committed.readText().replace("\r\n", "\n"))
    }

    @Test
    fun `every verb is remote, has a class and takes no path`() {
        val commands = JsonParser.parseString(RemoteVerbManifestGenerator.render())
            .asJsonObject.getAsJsonArray("commands").map { it.asJsonObject }
        assertEquals(RemoteVerbManifestGenerator.specs.size, commands.size)
        commands.forEach { entry ->
            val confirm = entry.getAsJsonObject("remote").get("confirm").asString
            assertTrue(confirm in RemoteConfirm.entries.map { it.wire })
            assertTrue(RemoteRiskClass.fromWire(entry.get("risk").asString) != null)
            assertTrue(entry.getAsJsonArray("args").none { it.asJsonObject.get("kind").asString == "path" })
        }
    }

    @Test
    fun `cliVersion 1_1 preserves since 1_0 on existing verbs and marks channel verbs 1_1`() {
        val root = JsonParser.parseString(RemoteVerbManifestGenerator.render()).asJsonObject
        assertEquals("1.1", root.get("cliVersion").asString)
        val byName = root.getAsJsonArray("commands").associate {
            val obj = it.asJsonObject
            obj.get("name").asString to obj
        }
        assertEquals(9, byName.size)
        listOf("commands", "version", "status", "quit", "playback-stop", "playback-pause", "playback-resume")
            .forEach { verb ->
                val obj = requireNotNull(byName[verb])
                assertEquals("1.0", obj.get("since").asString)
                assertEquals("1.0", obj.getAsJsonObject("remote").get("since").asString)
            }
        listOf("stream-next", "stream-previous").forEach { verb ->
            val obj = requireNotNull(byName[verb])
            assertEquals("1.1", obj.get("since").asString)
            assertEquals("1.1", obj.getAsJsonObject("remote").get("since").asString)
            assertEquals(RemoteRiskClass.READS_USER_DATA.wire, obj.get("risk").asString)
            assertEquals(RemoteConfirm.GRANT.wire, obj.getAsJsonObject("remote").get("confirm").asString)
            assertEquals(false, obj.get("idempotent").asBoolean)
        }
    }

    private companion object {
        const val COMMITTED = "../docs/cli-commands.json"
    }
}
