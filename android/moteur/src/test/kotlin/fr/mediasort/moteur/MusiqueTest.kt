package fr.mediasort.moteur

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest

/** Pochettes, tags étendus, nettoyage, contrôles et MusicBrainz. Les fichiers écrits sont relus par Mutagen et FFmpeg. */
class MusiqueTest {
    private lateinit var t: File
    private lateinit var r: File
    private val p: Progression = { _, _, _ -> }
    private val s: Stop = { false }
    private val internet = Internet.ouvrir

    private fun cmd(vararg a: String): String {
        val x = ProcessBuilder(*a).redirectErrorStream(true).start()
        val o = x.inputStream.bufferedReader().readText()
        assertEquals("${a.toList()} : $o", 0, x.waitFor())
        return o.trim()
    }
    private fun py(code: String, vararg a: String) = cmd("python3", "-c", code, *a)
    private fun etat(d: File) = d.walk().filter { it.isFile && ".MediaSort" !in it.path }
        .associate { it.relativeTo(d).path to (MessageDigest.getInstance("SHA-256").digest(it.readBytes()).toList() to it.lastModified()) }
    private fun son(f: File) = cmd("ffmpeg", "-nostdin", "-v", "error", "-i", f.path, "-map", "0:a", "-f", "md5", "-")

    private fun morceau(nom: String, vararg options: String): File {
        val f = File(r, nom)
        f.parentFile.mkdirs()
        cmd("ffmpeg", "-nostdin", "-v", "error", "-f", "lavfi", "-i", "sine=f=${300 + nom.length * 10}:d=2", *options, f.path)
        f.setLastModified(1516500000000)
        return f
    }
    /** Un morceau sans son réel, pour les règles qui ne regardent que les tags. */
    private fun faux(nom: String, vararg x: Pair<Tag, String>, image: Boolean = false) = Morceau(Fichier(File(r, nom), r)).also { it.son = Son.MP3; it.tags = x.toMap(); it.illustre = image }

    private fun image(nom: String, cote: Int): Pochette {
        val f = File(t, nom)
        py("import sys;from PIL import Image;Image.effect_noise((int(sys.argv[2]),int(sys.argv[2])),60).convert('RGB').save(sys.argv[1])", f.path, "$cote")
        return Pochette(f.readBytes())
    }

    @Before fun debut() {
        t = Files.createTempDirectory("ms").toFile().canonicalFile
        r = File(t, "tel").also { it.mkdirs() }
        Lieux.base = File(r, ".MediaSort")
        Lieux.volumes = listOf(r)
    }
    @After fun fin() { Internet.ouvrir = internet; t.deleteRecursively() }

    /** Tout ce que voit Mutagen, sans passer par nos tables. */
    private val lecteur = """
import sys,mutagen,base64,hashlib
from mutagen.flac import Picture
f=mutagen.File(sys.argv[1]);k=type(f).__name__;t=f.tags;o={}
def h(b): return hashlib.md5(bytes(b)).hexdigest()
pics=[]
if k=='MP3':
    for n,c in dict(piste='TRCK',disque='TPOS',compositeur='TCOM',editeur='TPUB',tempo='TBPM',compilation='TCMP').items(): o[n]=str(t.get(c) or '')
    o['commentaire']='|'.join(x.text[0] for x in t.getall('COMM') if x.desc=='');o['paroles']='|'.join(x.text for x in t.getall('USLT'))
    pics=[(int(x.type),x.mime,h(x.data)) for x in t.getall('APIC')]
elif k=='MP4':
    g=lambda c:(t.get(c) or [''])[0]
    o['piste']='%d/%d'%g('trkn');o['disque']='%d/%d'%g('disk') if 'disk' in t else ''
    o['compositeur']=g('\xa9wrt');o['editeur']=bytes(g('----:com.apple.iTunes:LABEL') or b'').decode();o['tempo']=str(g('tmpo'));o['compilation']='1' if t.get('cpil') else ''
    o['commentaire']=g('\xa9cmt');o['paroles']=g('\xa9lyr')
    pics=[(3,'image/png' if x.imageformat==14 else 'image/jpeg',h(x)) for x in t.get('covr',[])]
else:
    g=lambda c:'|'.join(t.get(c,[]))
    o=dict(piste=g('tracknumber')+'/'+g('tracktotal'),disque=g('discnumber')+('/'+g('disctotal') if g('disctotal') else ''),compositeur=g('composer'),editeur=g('organization'),tempo=g('bpm'),compilation=g('compilation'),commentaire=g('comment'),paroles=g('lyrics'))
    l=f.pictures if k=='FLAC' else [Picture(base64.b64decode(x)) for x in t.get('metadata_block_picture',[])]
    pics=[(int(x.type),x.mime,h(x.data)) for x in l]
sys.stdout.reconfigure(encoding='utf-8')
print('~'.join(o.get(c,'') for c in 'piste disque compositeur editeur tempo compilation commentaire paroles'.split()).replace('\n','\\n'))
print(sorted(pics))
"""
    private fun md5(x: ByteArray) = MessageDigest.getInstance("MD5").digest(x).joinToString("") { "%02x".format(it) }

    @Test fun tagsEtendusEtPochettes() {
        val meta = arrayOf("-metadata", "title=Été", "-metadata", "comment=ancien")
        val l = listOf(
            morceau("a.mp3", *meta, "-id3v2_version", "3", "-write_id3v1", "1"), morceau("b.mp3", *meta, "-id3v2_version", "4"),
            morceau("nu.mp3", "-map_metadata", "-1", "-id3v2_version", "0"), morceau("a.flac", *meta), morceau("nu.flac", "-map_metadata", "-1"),
            morceau("a.ogg", *meta, "-c:a", "libvorbis"), morceau("a.opus", *meta, "-c:a", "libopus"),
            morceau("a.m4a", *meta), morceau("b.m4a", *meta, "-movflags", "+faststart"),
        )
        val avant = etat(r)
        val sons = l.associateWith(::son)
        val grande = image("g.jpg", 1200)
        val png = image("p.png", 90)
        assertEquals(1200 to 1200, dimensions(grande))
        assertEquals(90 to 90, dimensions(png))
        val voulu = mapOf(Tag.PISTE to "3/12", Tag.DISQUE to "1/2", Tag.COMPOSITEUR to "Søren", Tag.EDITEUR to "Label & Cie", Tag.TEMPO to "128", Tag.COMPILATION to "1",
            Tag.COMMENTAIRE to "Très bon\nvraiment", Tag.PAROLES to "Ligne 1\nLigne é\n\nFin 東京")
        fun inscrire(prep: (Morceau) -> Unit): List<Morceau> {
            val m = l.map(::lireMorceau).onEach(prep)
            assertEquals(l.size to emptyList<String>(), inscrireTags(m, p, s))
            for (f in l) { assertEquals(f.name, sons[f], son(f)); assertEquals(1516500000000, f.lastModified()) }
            return m
        }
        inscrire { it.proposes = voulu; it.pochette = ChoixPochette(grande) }
        for (f in l) {
            val (x, y) = py(lecteur, f.path).lines()
            assertEquals(f.name, "3/12~1/2~Søren~Label & Cie~128~1~Très bon\\nvraiment~Ligne 1\\nLigne é\\n\\nFin 東京", x)
            assertEquals(f.name, "[(3, 'image/jpeg', '${md5(grande.donnees)}')]", y)
            val m = lireMorceau(f)
            assertEquals(f.name, voulu, m.tags - Tag.TITRE)
            assertTrue(m.illustre)
            assertEquals("Été".takeIf { "nu" !in f.name }.orEmpty(), m.t(Tag.TITRE))
        }
        // une seule chose change, le reste demeure
        inscrire { it.pochette = ChoixPochette(png) }
        for (f in l) {
            assertEquals(f.name, "[(3, 'image/png', '${md5(png.donnees)}')]", py(lecteur, f.path).lines()[1])
            assertEquals(f.name, voulu, lireMorceau(f).tags - Tag.TITRE)
        }
        inscrire { m -> m.proposes = voulu.keys.associateWith { "" }; m.pochette = ChoixPochette(null) }
        for (f in l) {
            assertEquals(f.name, "[]", py(lecteur.replace("'%d/%d'%g('trkn')", "''"), f.path).lines()[1])
            assertEquals(f.name, emptyMap<Tag, String>(), lireMorceau(f).tags - Tag.TITRE)
        }
        // rien à faire : aucun fichier touché, aucune ligne au journal
        val m = l.map(::lireMorceau).onEach { it.pochette = ChoixPochette(null); it.proposes = mapOf(Tag.PAROLES to " ") }
        assertEquals(0, inscrireTags(m, p, s).first)
        repeat(3) { assertEquals(emptyList<String>(), annuler(dernierJournal()!!).erreurs) }
        assertEquals(avant, etat(r))
        assertEquals(0L, poidsOriginaux())
    }

    @Test fun autresImagesEtChampsGardes() {
        val l = listOf(morceau("a.mp3", "-id3v2_version", "3"), morceau("a.flac"), morceau("a.ogg", "-c:a", "libvorbis"))
        for (f in l) py("""
import sys,mutagen,base64
from mutagen.id3 import APIC,COMM,USLT
from mutagen.flac import Picture
f=mutagen.File(sys.argv[1])
def pic(ty,d):
    p=Picture();p.type=ty;p.mime='image/jpeg';p.desc='d\u00e9j\u00e0';p.data=b'\xff\xd8'+d*50;return p
if type(f).__name__=='MP3':
    for ty,d in ((4,b'dos'),(3,b'devant')): f.tags.add(APIC(encoding=1,mime='image/jpeg',type=ty,desc='d\u00e9j\u00e0 %d'%ty,data=b'\xff\xd8'+d*50))
    f.tags.add(COMM(encoding=0,lang='eng',desc='iTunNORM',text='0001'));f.tags.add(COMM(encoding=1,lang='fra',desc='',text='le mien'))
    f.save(v2_version=3)
else:
    f['comment']=['le mien'];f['tracknumber']=['4'];f['totaltracks']=['9'];f['label']=['Vieux']
    for ty,d in ((4,b'dos'),(3,b'devant')):
        if type(f).__name__=='FLAC': f.add_picture(pic(ty,d))
        else: f['metadata_block_picture']=f.get('metadata_block_picture',[])+[base64.b64encode(pic(ty,d).write()).decode()]
    f.save()
""", f.path)
        val x = image("x.jpg", 50)
        for (f in l) {
            val m = lireMorceau(f)
            assertEquals("le mien", m.t(Tag.COMMENTAIRE))
            assertTrue(String(pochetteDe(f)!!.donnees, Charsets.ISO_8859_1).contains("devant"))
            if (f != l[0]) { assertEquals("4/9", m.t(Tag.PISTE)); assertEquals("Vieux", m.t(Tag.EDITEUR)) }
            m.pochette = ChoixPochette(x); m.proposes = mapOf(Tag.COMMENTAIRE to "nouveau", Tag.EDITEUR to "Neuf", Tag.PISTE to "5")
            assertEquals(1 to emptyList<String>(), inscrireTags(listOf(m), p, s))
            val images = py(lecteur, f.path).lines()[1]
            assertTrue(images, images.startsWith("[(3, ") && images.contains("(4, ") && images.count { it == '(' } == 2)
            assertEquals("5", lireMorceau(f).t(Tag.PISTE))
            assertEquals("Neuf", lireMorceau(f).t(Tag.EDITEUR))
        }
        assertEquals("0001", py("import sys,mutagen;print([x.text[0] for x in mutagen.File(sys.argv[1]).tags.getall('COMM') if x.desc=='iTunNORM'][0])", l[0].path))
    }

    @Test fun nettoyage() {
        fun n(o: Nettoyage, vararg x: Pair<Tag, String>) = faux("d/a.mp3", *x).let { m -> proposerNettoyage(listOf(m), o); m.proposes }
        val base = Nettoyage()
        assertEquals(emptyMap<Tag, String>(), n(base, Tag.TITRE to "Hurt", Tag.ARTISTE to "AC/DC", Tag.PAROLES to "a  b"))
        assertEquals(mapOf(Tag.TITRE to "Hells Bells", Tag.ALBUM to "Back in Black"), n(base, Tag.TITRE to " Hells_Bells", Tag.ALBUM to "Back  in Black"))
        assertEquals(mapOf(Tag.TITRE to "Hurt"), n(base, Tag.TITRE to "Hurt (Official Video)"))
        assertEquals(mapOf(Tag.TITRE to "hells bells"), n(base, Tag.TITRE to "hells_bells (Official Video)"))
        for (a in listOf("Eminem feat. Dido", "Eminem ft. Dido", "Eminem ft Dido", "Eminem Featuring Dido", "Eminem (feat. Dido)"))
            assertEquals(a, mapOf(Tag.ARTISTE to "Eminem", Tag.TITRE to "Stan (feat. Dido)"), n(base, Tag.ARTISTE to a, Tag.TITRE to "Stan"))
        assertEquals(mapOf(Tag.TITRE to "Stan (feat. Dido)"), n(base, Tag.ARTISTE to "Eminem", Tag.TITRE to "Stan ft. Dido"))
        assertEquals(mapOf(Tag.TITRE to "Stan (Live) (feat. Dido)"), n(base, Tag.ARTISTE to "Eminem", Tag.TITRE to "Stan [Featuring Dido] (Live)"))
        assertEquals(mapOf(Tag.ARTISTE to "Eminem"), n(base, Tag.ARTISTE to "Eminem feat. Dido", Tag.TITRE to "Stan (feat. Dido)"))
        for (x in listOf("The Feat of Strength", "Left Alone", "Swift Kick", "Featuring Nobody")) assertEquals(x, emptyMap<Tag, String>(), n(base, Tag.TITRE to x))
        assertEquals("Hells Bells", changerCasse("HELLS BELLS", Casse.MOTS))
        assertEquals("Thunderstruck", changerCasse("THUNDERSTRUCK", Casse.MOTS))
        for (x in listOf("AC/DC", "ABBA", "DJ Shadow", "McCartney", "iPhone", "U2", "Part II")) assertEquals(x, changerCasse(x, Casse.MOTS))
        assertEquals("Part II", changerCasse("PART II", Casse.MOTS))
        assertEquals("L'été À Paris (Live) Jean-Michel", changerCasse("l'été à paris (live) jean-michel", Casse.MOTS))
        assertEquals("Hells bells", changerCasse("Hells Bells", Casse.DEBUT))
        assertEquals("(I can't get no) satisfaction", changerCasse("(i Can't Get No) Satisfaction", Casse.DEBUT))
        assertEquals(mapOf(Tag.TITRE to "Hells bells"), n(Nettoyage(casse = Casse.DEBUT), Tag.TITRE to "Hells Bells", Tag.ARTISTE to "Johnny Cash"))
        assertEquals(mapOf(Tag.TITRE to "Stan (feat. Dido)"), n(Nettoyage(casse = Casse.MOTS), Tag.TITRE to "stan (feat. dido)"))
        assertEquals(mapOf(Tag.ALBUM to "Best Of $1"), n(Nettoyage(chercher = "[cd]", remplacer = "$1"), Tag.ALBUM to "Best Of [CD]", Tag.TITRE to "cd"))
        val l = listOf("d/10 x.mp3", "d/2 x.mp3", "d/1 x.mp3", "e/z.mp3").map { faux(it) } + faux("d/3.mp3", Tag.DISQUE to "2/2")
        proposerNettoyage(l, Nettoyage(numeroter = true))
        assertEquals(listOf("3/3", "2/3", "1/3", "1/1", "1/1"), l.map { it.proposes[Tag.PISTE] })
    }

    @Test fun controles() {
        fun a(n: Int, artiste: String, vararg x: Pair<Tag, String>, image: Boolean = true) =
            faux("al/$n.mp3", Tag.TITRE to "T$n", Tag.ARTISTE to artiste, Tag.ALBUM to "Été", Tag.PISTE to "$n", Tag.ANNEE to "1998", Tag.GENRE to "Pop", *x, image = image)
        val propre = (1..4).map { a(it, "Björk") }
        assertEquals(emptyList<Souci>(), controler(propre))
        val l = listOf(a(1, "The Beatles"), a(2, "The Beatles"), a(4, "beatles", Tag.ANNEE to "2009-01-02", image = false), a(5, "Beatles", Tag.ALBUM to "ete"), a(5, "The Beatles", Tag.PISTE to "2/6"),
            faux("seul.mp3"))
        val x = controler(l).groupBy { it.defaut }
        assertEquals(setOf(Defaut.MANQUE, Defaut.ARTISTE, Defaut.ALBUM, Defaut.ANNEE, Defaut.DOUBLE, Defaut.ABSENTE, Defaut.POCHETTE), x.keys)
        assertEquals(listOf(Tag.TITRE, Tag.ARTISTE, Tag.ALBUM, Tag.GENRE), x.getValue(Defaut.MANQUE).map { it.manquant })
        assertEquals("The Beatles", x.getValue(Defaut.ARTISTE).single().titre)
        assertEquals(mapOf(l[2] to mapOf(Tag.ARTISTE to "The Beatles"), l[3] to mapOf(Tag.ARTISTE to "The Beatles")), x.getValue(Defaut.ARTISTE).single().tags)
        assertEquals(mapOf(l[3] to mapOf(Tag.ALBUM to "Été")), x.getValue(Defaut.ALBUM).single().tags)
        assertEquals(mapOf(l[2] to mapOf(Tag.ANNEE to "1998")), x.getValue(Defaut.ANNEE).single().tags)
        assertEquals("Il manque les pistes 3, 6 sur 6.", x.getValue(Defaut.ABSENTE).single().detail)
        assertEquals(l[0], x.getValue(Defaut.POCHETTE).single().source)
        val compil = (1..3).map { a(it, "A$it") }
        assertEquals(List(3) { mapOf(Tag.ARTISTE_ALBUM to DIVERS) }, controler(compil).single().tags.values.toList())
        // une piste isolée d'un album, deux disques, « Simon & Garfunkel »
        assertEquals(emptyList<Souci>(), controler(listOf(a(9, "X"))))
        assertEquals(emptyList<Souci>(), controler(listOf(a(1, "X", Tag.DISQUE to "1/2"), a(1, "X", Tag.DISQUE to "2/2"))))
        assertEquals(cle("Simon & Garfunkel"), cle("simon and garfunkel"))
        assertEquals(cle("Les Rita Mitsouko"), cle("Rita Mitsouko"))
        assertNotEquals(cle("The The"), cle(""))
        assertNotEquals(cle("東京"), cle("大阪"))
    }

    @Test fun completerLesGenres() {
        val pop = faux("al/1.mp3", Tag.ARTISTE to "Björk", Tag.ALBUM to "Été", Tag.GENRE to "Pop")
        val b = faux("al/2.mp3", Tag.ARTISTE to "Björk", Tag.ALBUM to "ete", Tag.GENRE to " unknown ")
        val c = faux("al/3.mp3", Tag.ARTISTE to "bjork", Tag.ALBUM to "Été")
        val d = faux("x/Björk - Joga.mp3", Tag.ARTISTE to "Björk")
        val e = faux("x/Autre - Truc.mp3", Tag.GENRE to "rock")
        val l = listOf(pop, b, c, d, e)
        assertEquals(listOf(false, true, true, true, false), l.map { manque(it, Tag.GENRE) })
        // « Other » est un vrai titre, pas un vrai genre
        assertFalse(manque(faux("a.mp3", Tag.TITRE to "Other"), Tag.TITRE))
        val x = controler(l)
        assertEquals(listOf(b, c, d), x.single { it.manquant == Tag.GENRE }.morceaux)
        assertEquals(mapOf(b to mapOf(Tag.GENRE to "Pop"), c to mapOf(Tag.GENRE to "Pop")), x.single { it.defaut == Defaut.GENRE }.tags)
        assertEquals(listOf("Pop"), suggestions(b, Tag.GENRE, l, emptyMap()))
        assertEquals(listOf("Pop"), suggestions(d, Tag.GENRE, l, emptyMap()))
        assertEquals(emptyList<String>(), suggestions(e, Tag.GENRE, l, emptyMap()))
        // un choix pas encore inscrit sert déjà aux suivants
        assertEquals(listOf("Jazz", "Pop"), suggestions(c, Tag.GENRE, l, mapOf(b to "Jazz")))
        assertEquals("Autre", suggestions(e, Tag.ARTISTE, l, emptyMap())[0])
        assertEquals("Truc", suggestions(e, Tag.TITRE, l, emptyMap()).single())
        assertEquals("de cet album" to listOf(c), compagnons(b, Tag.GENRE, listOf(b, c, d)))
        assertEquals("de cet artiste" to listOf(b, c), compagnons(d, Tag.GENRE, listOf(b, c, d)))
        assertEquals(0, compagnons(b, Tag.TITRE, listOf(b, c, d)).second.size)
        assertEquals(listOf("Pop", "rock"), genresUtilises(l))
        assertEquals(listOf("rock", "Variété française", "Mon genre"), listOf("ROCK", " variété Française", "Mon genre ").map { genreConnu(it, genresUtilises(l)) })
        assertEquals(GENRES_PROPOSES.size, GENRES_PROPOSES.distinctBy { it.lowercase() }.size)
    }

    @Test fun inscrireLesGenresChoisis() {
        for (x in listOf("mp3", "flac", "ogg", "m4a")) morceau("g/$x.$x", "-metadata", "title=T", "-metadata", "artist=A", *(if (x == "mp3") arrayOf("-metadata", "genre=Other") else emptyArray()))
        val avant = etat(r)
        val l = chercherMusique(r, p, s)
        assertEquals(4, l.count { manque(it, Tag.GENRE) })
        val voulus = l.zip(listOf("Électro", "Variété française", "R&B", "Mon genre à moi")).toMap()
        assertEquals(4 to emptyList<String>(), inscrireTags(proposerChoix(Tag.GENRE, voulus), p, s))
        for (m in chercherMusique(r, p, s)) {
            assertEquals(voulus.entries.single { it.key.nom == m.nom }.value, m.t(Tag.GENRE))
            assertEquals("T A", "${m.t(Tag.TITRE)} ${m.t(Tag.ARTISTE)}")
        }
        assertEquals(emptyList<String>(), annuler(dernierJournal()!!).erreurs)
        assertEquals(avant, etat(r))
    }

    @Test fun corrigerUnePochetteEtUnArtiste() {
        fun m(n: Int, artiste: String) = morceau("al/$n.mp3", "-metadata", "title=T$n", "-metadata", "artist=$artiste", "-metadata", "album=X", "-metadata", "track=$n", "-metadata", "genre=Pop", "-id3v2_version", "3")
        m(1, "Björk"); m(2, "Björk"); m(3, "bjork")
        val une = lireMorceau(File(r, "al/1.mp3")).also { it.pochette = ChoixPochette(image("c.jpg", 80)) }
        inscrireTags(listOf(une), p, s)
        val avant = etat(r)
        val soucis = controler(chercherMusique(r, p, s))
        assertEquals(listOf(Defaut.ARTISTE, Defaut.POCHETTE), soucis.map { it.defaut })
        assertEquals(2 to emptyList<String>(), inscrireTags(proposerCorrections(soucis), p, s))
        assertEquals(emptyList<Souci>(), controler(chercherMusique(r, p, s)))
        assertEquals(emptyList<String>(), annuler(dernierJournal()!!).erreurs)
        assertEquals(avant, etat(r))
    }

    // ------------------------------------------------------------- MusicBrainz, avec des réponses à la forme décrite dans sa documentation

    private fun credit(nom: String, id: String = "x") = JSONArray().put(JSONObject().put("name", nom).put("joinphrase", "").put("artist", JSONObject().put("id", id).put("name", nom)))

    @Test fun rechercheSurInternet() {
        val jpg = image("i.jpg", 40).donnees
        val demandes = ArrayList<String>()
        fun disque(n: Int, vararg titres: String) = JSONObject().put("position", n).put("format", "CD").put("track-count", titres.size)
            .put("tracks", JSONArray(titres.mapIndexed { i, x -> JSONObject().put("position", i + 1).put("number", "${i + 1}").put("title", x).put("artist-credit", credit("Daft Punk")) }))
        val complet = JSONObject().put("id", "abc").put("title", "Discovery").put("date", "2005-01-01").put("country", "FR").put("artist-credit", credit("Daft Punk"))
            .put("release-group", JSONObject().put("id", "grp").put("first-release-date", "2001-03-07").put("genres", JSONArray().put(JSONObject().put("name", "house").put("count", 5)).put(JSONObject().put("name", "electronic").put("count", 9))))
            .put("genres", JSONArray()).put("label-info", JSONArray().put(JSONObject().put("label", JSONObject.NULL)).put(JSONObject().put("label", JSONObject().put("name", "Virgin"))))
            .put("media", JSONArray().put(disque(1, "One More Time", "Aerodynamic", "Digital Love", "Harder, Better, Faster, Stronger")).put(disque(2, "Voyager", "Don\u2019t Stop")))
        Internet.ouvrir = { u ->
            demandes += u
            when {
                "/release?query=" in u -> JSONObject().put("releases", if ("%22" in u) JSONArray() else JSONArray().put(JSONObject().put("id", "abc").put("title", "Discovery").put("track-count", 6)
                    .put("artist-credit", credit("Daft Punk")).put("date", "2005").put("media", JSONArray().put(JSONObject().put("format", "CD").put("track-count", 6))))).toString().toByteArray()
                "/recording?query=" in u -> JSONObject().put("recordings", JSONArray().put(JSONObject().put("title", "Voyager").put("artist-credit", credit("Daft Punk"))
                    .put("releases", JSONArray().put(JSONObject().put("id", "abc").put("title", "Discovery"))))).toString().toByteArray()
                "/release/abc?" in u -> complet.toString().toByteArray()
                u.endsWith("release-group/grp/front-500") -> jpg
                else -> null
            }
        }
        val debut = System.currentTimeMillis()
        val e = Internet.chercherAlbums("Daft Punk", "Discovery (Deluxe: \"x\")").single()
        assertEquals("abc Daft Punk 2005 6 CD", "${e.id} ${e.artiste} ${e.annee} ${e.nbPistes} ${e.support}")
        assertEquals("Daft Punk", Internet.chercherTitre("Daft Punk", "Voyager").single().artiste)
        val x = Internet.charger("abc")
        assertTrue("une requête par seconde", System.currentTimeMillis() - debut >= 3300)
        assertEquals("2001 Electronic Virgin 2 6", "${x.annee} ${x.genre} ${x.editeur} ${x.disques} ${x.pistes.size}")
        val l = listOf(faux("d/01 - one more time.mp3"), faux("d/z.mp3", Tag.TITRE to "Harder Better Faster Stronger (Live)", Tag.ALBUM to "Vieux", image = true), faux("d/02.mp3"),
            faux("d/y.mp3", Tag.TITRE to "Dont stop"), faux("d/w.mp3", Tag.TITRE to "Autre chose", Tag.PISTE to "3"))
        val c = associer(l, x)
        assertEquals(listOf("1.1", "1.4", null, "2.2", null), l.map { m -> c[m]?.let { "${it.disque}.${it.numero}" } })
        val image = Internet.pochette(x)
        assertArrayEquals(jpg, image!!.donnees)
        proposerEdition(c, x, image, false)
        assertEquals(null, l[1].proposes[Tag.ALBUM])
        assertEquals(null, l[1].pochette)
        assertEquals(mapOf(Tag.TITRE to "One More Time", Tag.ARTISTE to "Daft Punk", Tag.ALBUM to "Discovery", Tag.ARTISTE_ALBUM to "Daft Punk", Tag.ANNEE to "2001",
            Tag.PISTE to "1/4", Tag.DISQUE to "1/2", Tag.GENRE to "Electronic", Tag.EDITEUR to "Virgin"), l[0].proposes)
        proposerEdition(c, x, image, true)
        assertEquals("Discovery", l[1].proposes[Tag.ALBUM])
        assertEquals("Don't Stop", l[3].proposes[Tag.TITRE])
        // rien d'autre que l'artiste, l'album et le titre ne part
        assertTrue(demandes.toString(), demandes.none { "mp3" in it || r.name in it })
        Internet.ouvrir = { null }
        assertThrows(IOException::class.java) { Internet.charger("abc") }
        Internet.ouvrir = { "<html>".toByteArray() }
        assertThrows(IOException::class.java) { Internet.chercherAlbums("a", "b") }
    }
}
