package com.mochyy.mochymusic.playback.dj
import org.junit.Assert.*
import org.junit.Test
class FmBulletinTest {
    private val now=1_800_000_000_000L
    private val feed=NewsFeed("https://example.org/feed",setOf("example.org"),"Prueba",false)
    private val item=FmNews("Huaraz inaugura biblioteca digital","https://example.org/nota",now-1000,feed)
    private val w=FmWeather("Ciudad de prueba",now-1000,now-1000,18.0,17.0,65,10.0,2,40)
    @Test fun weatherAttribution() { val s=FmBulletinRules.weather(w,WeatherFields(),now)!!; assertTrue(s.contains("Open Meteo")); assertTrue(s.contains("18")); assertTrue(s.contains("40")); assertFalse(s.contains("humedad")) }
    @Test fun staleWeather() { assertNull(FmBulletinRules.weather(w.copy(time=now-FmBulletinRules.WeatherAge-1),WeatherFields(),now)) }
    @Test fun weatherDisabledFields() { assertNull(FmBulletinRules.weather(w,WeatherFields(false,false,false,false),now)) }
    @Test fun regionalFilter() { assertTrue(FmBulletinRules.eligible(item,setOf(NewsCategory.LOCAL),"Huaraz, Áncash",now)); assertFalse(FmBulletinRules.eligible(item,setOf(NewsCategory.LOCAL),"Tacna",now)) }
    @Test fun freshness() { assertFalse(FmBulletinRules.eligible(item.copy(date=now+1),setOf(NewsCategory.LOCAL),"Huaraz",now)); assertFalse(FmBulletinRules.eligible(item.copy(date=now-FmBulletinRules.NewsAge-1),setOf(NewsCategory.LOCAL),"Huaraz",now)) }
    @Test fun links() { assertFalse(FmBulletinRules.trusted("https://example.org.evil.net/a",feed.hosts)); assertFalse(FmBulletinRules.trusted("http://example.org/a",feed.hosts)); assertTrue(FmBulletinRules.trusted(item.link,feed.hosts)) }
    @Test fun duplicates() { assertEquals(FmBulletinRules.key(item),FmBulletinRules.key(item.copy(title="HUARAZ inaugura biblioteca digital!"))) }
    @Test fun categoriesAndFilter() { assertEquals(NewsCategory.AI,FmBulletinRules.category(item.copy(title="Avances en inteligencia artificial"),"Huaraz")); assertNull(FmBulletinRules.category(item.copy(title="Elecciones en Huaraz"),"Huaraz")); assertEquals(NewsCategory.MUSIC,FmBulletinRules.category(item.copy(title="Festival de música"),"Huaraz")) }
    @Test fun dateAndCoordinate() { assertNotNull(FmBulletinRules.date("Sat, 12 Dec 2026 12:00:00 GMT")); assertNull(FmBulletinRules.date("sin fecha")); assertEquals(-9.5,FmBulletinRules.roundCoord(-9.526),0.00001) }
    @Test fun arbitration() { val a=BulletinArbiter(); val b=Bulletin(BulletinKind.WEATHER,"clima","fuente",now,"w"); val c=Bulletin(BulletinKind.NEWS,"noticia","fuente",now,"n"); assertEquals(b,a.select(b,c)); assertEquals(b,a.select(b,c)); a.consume(b.kind); assertEquals(c,a.select(b,c)) }
}
