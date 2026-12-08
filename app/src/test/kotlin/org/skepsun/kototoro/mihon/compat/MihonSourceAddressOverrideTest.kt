package org.skepsun.kototoro.mihon.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Contract test for [MihonSourceAddressOverride].
 *
 * - [MihonSourceAddressOverride.normalize] accepts a bare host (optionally with a port)
 * and the equivalent `https://` form, and rejects anything else (http scheme, paths,
 * user info, whitespace, query strings, blank input);
 * - [MihonSourceAddressOverride.resolve] swaps the authority of an `https` base URL while
 * keeping its path/query, and refuses invalid overrides.
 */
internal class MihonSourceAddressOverrideTest {

 @Test
 fun `normalize accepts bare host`() {
 assertNotNull(MihonSourceAddressOverride.normalize("example.org"))
 }

 @Test
 fun `normalize accepts https url with trailing slash`() {
 assertNotNull(MihonSourceAddressOverride.normalize("https://example.org/"))
 }

 @Test
 fun `normalize accepts host with port`() {
 assertNotNull(MihonSourceAddressOverride.normalize("example.org:8443"))
 }

 @Test
 fun `normalize rejects http scheme`() {
 assertNull(MihonSourceAddressOverride.normalize("http://example.org"))
 }

 @Test
 fun `normalize rejects url with path`() {
 assertNull(MihonSourceAddressOverride.normalize("https://example.org/path"))
 }

 @Test
 fun `normalize rejects url with user info`() {
 assertNull(MihonSourceAddressOverride.normalize("https://u@example.org"))
 }

 @Test
 fun `normalize rejects whitespace`() {
 assertNull(MihonSourceAddressOverride.normalize("a b"))
 }

 @Test
 fun `normalize rejects query string`() {
 assertNull(MihonSourceAddressOverride.normalize("example.org?x=1"))
 }

 @Test
 fun `normalize rejects blank input`() {
 assertNull(MihonSourceAddressOverride.normalize(""))
 }

 @Test
 fun `resolve keeps path of original url`() {
 assertEquals(
 "https://new.org/api",
 MihonSourceAddressOverride.resolve("https://old.org/api", "new.org"),
 )
 }

 @Test
 fun `resolve keeps trailing slash of original url`() {
 assertEquals(
 "https://new.org/",
 MihonSourceAddressOverride.resolve("https://old.org/", "new.org"),
 )
 }

 @Test
 fun `resolve rewrites url without path`() {
 assertEquals(
 "https://new.org",
 MihonSourceAddressOverride.resolve("https://old.org", "new.org"),
 )
 }

 @Test
 fun `resolve rejects invalid address`() {
 assertNull(MihonSourceAddressOverride.resolve("https://old.org/api", "http://new.org"))
 }
}
