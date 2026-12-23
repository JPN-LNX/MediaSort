package fr.mediasort.moteur

/**
 * Relit toutes les données d'un JPEG sans fabriquer l'image, pour repérer les parties brouillées qu'un lecteur
 * ordinaire masque : code inconnu, trop de coefficients dans un bloc, données qui s'arrêtent trop tôt ou en trop.
 */
private class Brouille : Exception() {
    override fun fillInStackTrace() = this
}

/** Les tables de décodage sont ailleurs, comme dans un TIFF compressé en JPEG : rien à conclure. */
private class SansTable : Exception() {
    override fun fillInStackTrace() = this
}

private class Table(longueurs: IntArray, symboles: IntArray) {
    /** Pour 16 bits lus d'avance : longueur du code et symbole, ou 0 si aucun code ne correspond. */
    val t = ShortArray(65536)

    init {
        var code = 0
        var k = 0
        for (l in 1..16) {
            repeat(longueurs[l]) {
                val a = code shl (16 - l)
                val b = minOf(65536, a + (1 shl (16 - l)))
                if (a < 65536) t.fill((l shl 8 or symboles[k]).toShort(), a, b)
                k++
                code++
            }
            code = code shl 1
        }
    }
}

private class Bits(val o: ByteArray, var p: Int) {
    private var acc = 0L
    private var n = 0
    private var ajoutes = 0         // bits inventés après la fin des données
    var nuls = true                 // tous les bits lus depuis la dernière remise à vrai valent zéro

    private fun remplir() {
        while (n <= 48) {
            var v = 0
            if (p < o.size) {
                val c = o[p].toInt() and 255
                if (c != 0xFF) { v = c; p++ }
                else if (p + 1 < o.size && o[p + 1].toInt() == 0) { v = c; p += 2 }
                else ajoutes += 8
            } else ajoutes += 8
            acc = acc shl 8 or v.toLong()
            n += 8
        }
    }

    fun lire(k: Int): Int {
        if (k == 0) return 0
        if (n < k) remplir()
        n -= k
        if (n < ajoutes) throw Brouille()
        val v = (acc ushr n).toInt() and ((1 shl k) - 1)
        if (v != 0) nuls = false
        return v
    }

    fun symbole(t: Table): Int {
        if (n < 16) remplir()
        val x = t.t[(acc ushr (n - 16)).toInt() and 0xFFFF].toInt() and 0xFFFF
        if (x == 0) throw Brouille()
        lire(x shr 8)
        return x and 255
    }

    /** Passe au marqueur suivant ; renvoie le nombre d'octets de données restés inutilisés. */
    fun finir(): Int {
        var reste = maxOf(0, n - ajoutes) / 8
        val a = p
        var constant = true
        while (p + 1 < o.size && !(o[p].toInt() == -1 && o[p + 1].toInt() != 0)) {
            if (o[p] != o[a]) constant = false
            p++
        }
        // certains appareils complètent les données par un même octet répété
        if (!constant) reste += p - a
        acc = 0; n = 0; ajoutes = 0
        return reste
    }
}

private class Composante(val id: Int, val h: Int, val v: Int) {
    var large = 0           // blocs par ligne, complétés
    var blocsL = 0          // blocs utiles, pour un passage séparé
    var blocsH = 0
    var nonNuls = LongArray(0)
    var dc = 0
    var tDc = 0
    var tAc = 0
}

/** Vrai si une partie de l'image est brouillée, faux si tout se lit, null si ce type de JPEG n'est pas contrôlé. */
fun jpegBrouille(o: ByteArray, debut: Int = 0): Boolean? {
    fun u8(p: Int) = if (p < o.size) o[p].toInt() and 255 else throw Brouille()
    fun u16(p: Int) = u8(p) shl 8 or u8(p + 1)
    val dcs = arrayOfNulls<Table>(4)
    val acs = arrayOfNulls<Table>(4)
    var comps = emptyList<Composante>()
    var progressif = false
    var precision = 8
    var intervalle = 0
    var hMax = 1
    var vMax = 1
    var mcuL = 0
    var mcuH = 0
    var scans = 0
    var p = debut + 2
    try {
        while (true) {
            if (u8(p) != 0xFF) throw Brouille()
            val m = u8(p + 1)
            if (m == 0xFF) { p++; continue }
            if (m == 0xD9) return if (scans == 0) null else false
            if (m == 0x01 || m in 0xD0..0xD7) { p += 2; continue }
            val fin = p + 2 + u16(p + 2)
            var q = p + 4
            when (m) {
                0xC4 -> while (q < fin) {
                    val c = u8(q)
                    val l = IntArray(17) { if (it == 0) 0 else u8(q + it) }
                    val s = l.sum()
                    if (s > 256 || c and 15 > 3) throw Brouille()
                    val t = Table(l, IntArray(s) { u8(q + 17 + it) })
                    if (c shr 4 == 0) dcs[c and 15] = t else acs[c and 15] = t
                    q += 17 + s
                }
                0xC0, 0xC1, 0xC2 -> {
                    progressif = m == 0xC2
                    precision = u8(q)
                    val h = u16(q + 1)
                    val l = u16(q + 3)
                    if (h == 0 || l == 0) return null
                    comps = List(u8(q + 5)) { Composante(u8(q + 6 + 3 * it), u8(q + 7 + 3 * it) shr 4, u8(q + 7 + 3 * it) and 15) }
                    if (comps.isEmpty() || comps.any { it.h !in 1..4 || it.v !in 1..4 }) throw Brouille()
                    hMax = comps.maxOf { it.h }; vMax = comps.maxOf { it.v }
                    mcuL = (l + 8 * hMax - 1) / (8 * hMax); mcuH = (h + 8 * vMax - 1) / (8 * vMax)
                    for (c in comps) {
                        c.large = mcuL * c.h
                        c.blocsL = ((l * c.h + hMax - 1) / hMax + 7) / 8
                        c.blocsH = ((h * c.v + vMax - 1) / vMax + 7) / 8
                        if (progressif) c.nonNuls = LongArray(c.large * mcuH * c.v)
                    }
                }
                0xC3, in 0xC5..0xC7, in 0xC9..0xCB, in 0xCD..0xCF -> return null    // sans perte ou arithmétique
                0xDD -> intervalle = u16(q)
                0xDA -> {
                    if (comps.isEmpty()) throw Brouille()
                    val ici = List(u8(q)) { i ->
                        val c = comps.find { it.id == u8(q + 1 + 2 * i) } ?: throw Brouille()
                        c.tDc = u8(q + 2 + 2 * i) shr 4 and 3; c.tAc = u8(q + 2 + 2 * i) and 3
                        c
                    }
                    q += 1 + 2 * ici.size
                    p = passage(o, fin, ici, dcs, acs, progressif, precision, u8(q), u8(q + 1), u8(q + 2) shr 4, intervalle, mcuL, mcuH)
                    scans++
                    continue
                }
            }
            p = fin
        }
    } catch (_: Brouille) {
        return true
    } catch (_: SansTable) {
        return null
    } catch (_: OutOfMemoryError) {
        return null
    }
}

private fun passage(
    o: ByteArray, debut: Int, comps: List<Composante>, dcs: Array<Table?>, acs: Array<Table?>, progressif: Boolean, precision: Int,
    ss: Int, se: Int, ah: Int, intervalle: Int, mcuL: Int, mcuH: Int
): Int {
    val b = Bits(o, debut)
    if (ss > 63 || se > 63 || progressif && ss > se) throw Brouille()
    var eob = 0
    var plats = 0
    val dcMax = 1 shl (precision + 4)
    fun continu(c: Composante) {
        val s = b.symbole(dcs[c.tDc] ?: throw SansTable())
        if (s > 16) throw Brouille()
        if (s > 0) {
            val v = b.lire(s)
            c.dc += if (v < 1 shl (s - 1)) v - (1 shl s) + 1 else v
            if (c.dc > dcMax || c.dc < -dcMax) throw Brouille()
        }
    }
    fun bloc(c: Composante, i: Int) {
        if (!progressif) {
            b.nuls = true
            continu(c)
            val t = acs[c.tAc] ?: throw SansTable()
            var k = 1
            var n = 0
            while (k < 64) {
                val x = b.symbole(t)
                val s = x and 15
                if (s == 0) { if (x == 0xF0) { k += 16; if (k > 64) throw Brouille(); continue } else break }
                k += x shr 4
                if (k > 63) throw Brouille()
                b.lire(s)
                k++; n++
            }
            // un secteur effacé (rempli de zéros) donne des blocs pleins lus dans des bits tous nuls, au milieu de blocs vides pour la couleur
            if (!b.nuls) plats = 0 else if (n > 10) plats++
            if (plats >= 8) throw Brouille()
            return
        }
        if (ss == 0) {
            if (ah == 0) continu(c) else b.lire(1)
            return
        }
        val nn = c.nonNuls
        var k = ss
        if (ah == 0) {
            if (eob > 0) { eob--; return }
            val t = acs[c.tAc] ?: throw SansTable()
            while (k <= se) {
                val x = b.symbole(t)
                val r = x shr 4
                val s = x and 15
                if (s == 0) {
                    if (r == 15) { k += 16; continue }
                    eob = (1 shl r) + b.lire(r) - 1
                    break
                }
                k += r
                if (k > se) throw Brouille()
                b.lire(s)
                nn[i] = nn[i] or (1L shl k)
                k++
            }
            return
        }
        if (eob == 0) {
            val t = acs[c.tAc] ?: throw SansTable()
            while (k <= se) {
                val x = b.symbole(t)
                var r = x shr 4
                val s = x and 15
                if (s > 1) throw Brouille()
                if (s == 1) b.lire(1)
                else if (r != 15) { eob = (1 shl r) + b.lire(r); break }
                while (k <= se) {
                    if (nn[i] ushr k and 1L != 0L) b.lire(1) else if (--r < 0) break
                    k++
                }
                if (s == 1) {
                    if (k > se) throw Brouille()
                    nn[i] = nn[i] or (1L shl k)
                }
                k++
            }
        }
        if (eob > 0) {
            while (k <= se) { if (nn[i] ushr k and 1L != 0L) b.lire(1); k++ }
            eob--
        }
    }
    comps.forEach { it.dc = 0 }
    val seul = comps.singleOrNull()
    val total = if (seul != null) seul.blocsL * seul.blocsH else mcuL * mcuH
    for (n in 0 until total) {
        if (intervalle > 0 && n > 0 && n % intervalle == 0) {
            if (b.finir() > 64) throw Brouille()
            if (b.p + 1 >= o.size || (o[b.p + 1].toInt() and 0xF8) != 0xD0) throw Brouille()
            b.p += 2
            eob = 0
            comps.forEach { it.dc = 0 }
        }
        if (seul != null) bloc(seul, n / seul.blocsL * seul.large + n % seul.blocsL)
        else for (c in comps) for (y in 0 until c.v) for (x in 0 until c.h)
            bloc(c, (n / mcuL * c.v + y) * c.large + n % mcuL * c.h + x)
    }
    if (b.finir() > 1024) throw Brouille()
    return b.p
}
