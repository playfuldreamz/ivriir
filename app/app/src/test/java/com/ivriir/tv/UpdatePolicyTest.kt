package com.ivriir.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the update policy. Each case is a real way a naive implementation goes wrong, so reverting
 * the comparison/filter logic fails here instead of shipping a downgrade or a wrong file.
 */
class UpdatePolicyTest {

    private fun ver(s: String) = UpdatePolicy.parseVersion(s)!!

    private fun rel(
        tag: String?,
        assets: List<String> = listOf("app.apk"),
        draft: Boolean = false,
        prerelease: Boolean = false,
    ) = UpdatePolicy.Release(
        tagName = tag,
        name = "n",
        body = "b",
        draft = draft,
        prerelease = prerelease,
        assets = assets,
        assetSizes = assets.associateWith { 1000L },
    )

    // --- parse --------------------------------------------------------------------------------

    @Test
    fun `parses with and without the v prefix`() {
        assertEquals(UpdatePolicy.Version(1, 2, 3), UpdatePolicy.parseVersion("v1.2.3"))
        assertEquals(UpdatePolicy.Version(1, 2, 3), UpdatePolicy.parseVersion("1.2.3"))
    }

    @Test
    fun `rejects malformed tags`() {
        for (bad in listOf(null, "", "v", "1.2", "1.2.3.4", "1.2.x", "v1.2.3-rc1", "latest")) {
            assertNull("should reject '$bad'", UpdatePolicy.parseVersion(bad))
        }
    }

    // --- compare ------------------------------------------------------------------------------

    @Test
    fun `strictly newer is an update`() {
        assertTrue(UpdatePolicy.isNewer(ver("0.2.2"), ver("0.2.1")))
        assertTrue(UpdatePolicy.isNewer(ver("0.3.0"), ver("0.2.9")))
        assertTrue(UpdatePolicy.isNewer(ver("1.0.0"), ver("0.9.9")))
    }

    @Test
    fun `equal or older is not an update`() {
        assertFalse(UpdatePolicy.isNewer(ver("0.2.1"), ver("0.2.1")))
        assertFalse(UpdatePolicy.isNewer(ver("0.2.0"), ver("0.2.1")))
        assertFalse(UpdatePolicy.isNewer(ver("0.1.9"), ver("0.2.1")))
    }

    @Test
    fun `numeric compare is not lexical`() {
        // "0.10.0" must beat "0.9.0"; a string compare would say otherwise.
        assertTrue(UpdatePolicy.isNewer(ver("0.10.0"), ver("0.9.0")))
    }

    // --- asset --------------------------------------------------------------------------------

    @Test
    fun `picks the apk and ignores other assets`() {
        val r = rel("v0.2.2", assets = listOf("notes.txt", "app.apk", "app.apk.sha256"))
        assertEquals("app.apk", UpdatePolicy.pickAsset(r)?.first)
    }

    @Test
    fun `no apk asset yields null`() {
        assertNull(UpdatePolicy.pickAsset(rel("v0.2.2", assets = listOf("notes.txt"))))
    }

    // --- release selection --------------------------------------------------------------------

    @Test
    fun `skips drafts and pre-releases`() {
        val current = ver("0.2.1")
        assertNull(UpdatePolicy.pickRelease(listOf(rel("v0.2.2", draft = true)), current))
        assertNull(UpdatePolicy.pickRelease(listOf(rel("v0.2.2", prerelease = true)), current))
    }

    @Test
    fun `skips malformed tags`() {
        assertNull(UpdatePolicy.pickRelease(listOf(rel("latest"), rel("v1.2")), ver("0.2.1")))
    }

    @Test
    fun `picks the highest newer release regardless of list order`() {
        val current = ver("0.2.1")
        val got = UpdatePolicy.pickRelease(
            listOf(rel("v0.2.2"), rel("v0.4.0"), rel("v0.3.5")),
            current,
        )
        assertEquals("v0.4.0", got?.tagName)
    }

    @Test
    fun `ignores releases that are not newer`() {
        val got = UpdatePolicy.pickRelease(
            listOf(rel("v0.2.1"), rel("v0.2.0")),
            ver("0.2.1"),
        )
        assertNull(got)
    }

    @Test
    fun `a release with no apk is skipped in favour of one that has it`() {
        val got = UpdatePolicy.pickRelease(
            listOf(rel("v0.3.0", assets = listOf("notes.txt")), rel("v0.2.5")),
            ver("0.2.1"),
        )
        assertEquals("v0.2.5", got?.tagName)
    }

    @Test
    fun `pre-release-only repo yields no update rather than a failure`() {
        // Exactly the real repo today: v0.2.0 exists only as a pre-release.
        assertNull(UpdatePolicy.pickRelease(listOf(rel("v0.2.0", prerelease = true)), ver("0.2.0")))
    }

    @Test
    fun `display version strips the prefix`() {
        assertEquals("1.2.3", UpdatePolicy.displayVersion("v1.2.3"))
        assertEquals("weird", UpdatePolicy.displayVersion("weird"))
        assertNotNull(UpdatePolicy.displayVersion(null))
    }
}
