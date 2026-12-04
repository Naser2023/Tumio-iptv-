package app.tumio

import org.junit.Assert.*
import org.junit.Test

class ParseTest {
    @Test fun addonBase() {
        assertEquals("https://x.com/a", Parse.addonBase("stremio://x.com/a/manifest.json"))
        assertEquals("https://x.com", Parse.addonBase(" https://x.com/ "))
    }
    @Test fun catalog() {
        val l = Parse.catalog("""{"metas":[{"id":"tt1","type":"movie","name":"A","poster":"p","imdbRating":"7.1","genres":["Drama"]}]}""")
        assertEquals(1, l.size); assertEquals("7.1", l[0].rating); assertEquals("Drama", l[0].genres[0])
    }
    @Test fun meta() {
        val m = Parse.metaResponse("""{"meta":{"id":"tt2","type":"series","name":"S","videos":[{"id":"tt2:1:1","season":1,"episode":1,"title":"Pilot"}]}}""")!!
        assertEquals(1, m.episodes.size); assertEquals("Pilot", m.episodes[0].title)
    }
    @Test fun streams() {
        val s = Parse.streams("""{"streams":[{"url":"https://a/b.m3u8","name":"N","title":"T"},{"infoHash":"abc"}]}""")
        assertEquals(1, s.size); assertEquals("N - T", s[0].title)
    }
    @Test fun manifest() {
        val a = Parse.manifest("b", """{"name":"X","resources":["catalog",{"name":"stream"}]}""")
        assertTrue(a.resources.contains("stream"))
    }
}

class ParseTest2 {
    @Test fun torrentsAndExternal() {
        val j = """{"streams":[{"infoHash":"abc","name":"T"},{"externalUrl":"https://x.y/z","name":"E"},{"ytId":"abc123"}]}"""
        assertEquals(1, Parse.torrentCount(j)); assertEquals(2, Parse.externalLinks(j).size); assertEquals(0, Parse.streams(j).size)
    }
    @Test fun archive() {
        val c = Parse.archiveCatalog("""{"response":{"docs":[{"identifier":"a1","title":"F","mediatype":"movies","year":"1950","description":["<b>x</b> y"]},{"identifier":"c","mediatype":"collection"}]}}""")
        assertEquals(1, c.size); assertEquals("ia:a1", c[0].id)
        val f = Parse.archiveFiles("a1", """{"files":[{"name":"big file.mp4","size":"2097152"},{"name":"s.mp4","size":"1048576"},{"name":"x.txt"}]}""")
        assertEquals(2, f.size); assertTrue(f[0].url.endsWith("s.mp4")); assertTrue(f[1].url.contains("big%20file.mp4"))
    }
}

class ParseTorrentTest {
    private val hash = "0123456789abcdef0123456789abcdef01234567"
    @Test fun torrentStreams() {
        val j = """{"streams":[{"infoHash":"$hash","fileIdx":2,"name":"Torrentio","title":"Movie 1080p","sources":["tracker:udp://t.example:80/announce","dht:$hash"]},{"infoHash":"bad"},{"infoHash":"$hash","url":"https://direct/x.mp4"}]}"""
        val t = Parse.torrents(j)
        assertEquals(1, t.size)
        assertEquals(hash, t[0].infoHash); assertEquals(2, t[0].fileIdx); assertEquals("Torrentio - Movie 1080p", t[0].title)
    }
    @Test fun magnetLink() {
        val m = Parse.magnet(hash, "My Movie", listOf("tracker:udp://t.example:80/announce", "dht:$hash"))
        assertTrue(m.startsWith("magnet:?xt=urn:btih:$hash"))
        assertTrue(m.contains("dn=My+Movie"))
        assertTrue(m.contains(java.net.URLEncoder.encode("udp://t.example:80/announce", "UTF-8")))
        assertFalse(m.contains("dht"))
    }
}
