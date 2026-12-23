"""MediaSort - contrôle des photos HEIC : la structure, puis le décodage de chaque morceau par FFmpeg."""
import struct
import subprocess


class Incomplet(Exception):
    """Le fichier s'arrête avant la fin annoncée."""


class NonGere(Exception):
    """Variante que ce contrôle ne sait pas lire."""


def _boites(t, a, b):
    while a + 8 <= b:
        n, genre, tete = int.from_bytes(t[a:a + 4], 'big'), t[a + 4:a + 8], 8
        if n == 1:
            n, tete = int.from_bytes(t[a + 8:a + 16], 'big'), 16
        elif n == 0:
            n = b - a
        if n < tete:
            raise NonGere('structure inattendue')
        if a + n > b:
            raise Incomplet
        yield genre, a + tete, a + n
        a += n


def _iloc(t, a):
    v, x = t[a], t[a + 4]
    y = t[a + 5]
    so, sl, sb, si = x >> 4, x & 15, y >> 4, (y & 15) if v else 0
    a += 6

    def lire(n):
        nonlocal a
        a += n
        return int.from_bytes(t[a - n:a], 'big')
    res = {}
    for _ in range(lire(4 if v == 2 else 2)):
        i, m = lire(4 if v == 2 else 2), (lire(2) & 15) if v else 0
        lire(2)
        base, morceaux = lire(sb), []
        for _ in range(lire(2)):
            if si:
                lire(si)
            o, n = lire(so), lire(sl)
            morceaux.append((base + o, n))
        res[i] = m, morceaux
    return res


def _iinf(t, a, b):
    v, a = t[a], a + 4
    a += 2 if v == 0 else 4
    res = {}
    for g, x, _ in _boites(t, a, b):
        if g == b'infe' and t[x] >= 2:
            n = 2 if t[x] == 2 else 4
            res[int.from_bytes(t[x + 4:x + 4 + n], 'big')] = t[x + 6 + n:x + 10 + n]
    return res


def _ipma(t, a):
    v, grand, res = t[a], t[a + 3] & 1, {}
    n, a = int.from_bytes(t[a + 4:a + 8], 'big'), a + 8
    for _ in range(n):
        k = 2 if v < 1 else 4
        i, c = int.from_bytes(t[a:a + k], 'big'), t[a + k]
        a += k + 1
        l = []
        for _ in range(c):
            l.append(int.from_bytes(t[a:a + 2], 'big') & 0x7FFF if grand else t[a] & 0x7F)
            a += 2 if grand else 1
        res[i] = l
    return res


def _hvcc(d):
    """Paramètres du décodeur au format Annexe B, et taille des longueurs de NAL."""
    out, a = b'', 23
    for _ in range(d[22]):
        n, a = struct.unpack('>H', d[a + 1:a + 3])[0], a + 3
        for _ in range(n):
            l = struct.unpack('>H', d[a:a + 2])[0]
            out += b'\0\0\0\1' + d[a + 2:a + 2 + l]
            a += 2 + l
    return out, (d[21] & 3) + 1


def _morceaux(t):
    """(paramètres, taille de longueur, données) de chaque image HEVC du fichier."""
    haut = list(_boites(t, 0, len(t)))
    metas = [(a, b) for g, a, b in haut if g == b'meta']
    if not metas:
        raise NonGere('pas de description')
    a, b = metas[0]
    m = {g: (x, y) for g, x, y in _boites(t, a + 4, b)}
    if not {b'iloc', b'iinf', b'iprp'} <= set(m):
        raise NonGere('description incomplète')
    lieux, genres = _iloc(t, m[b'iloc'][0]), _iinf(t, *m[b'iinf'])
    props, liens = [], {}
    for g, x, y in _boites(t, *m[b'iprp']):
        if g == b'ipco':
            props = list(_boites(t, x, y))
        elif g == b'ipma':
            liens.update(_ipma(t, x))
    images = []
    for i, (mode, l) in lieux.items():
        if mode == 1 and b'idat' in m:
            base, fin = m[b'idat']
        elif mode == 0:
            base, fin = 0, len(t)
        else:
            continue
        if any(base + o + n > fin for o, n in l):
            raise Incomplet
        if genres.get(i) != b'hvc1':
            continue
        conf = [props[k - 1] for k in liens.get(i, ()) if 0 < k <= len(props) and props[k - 1][0] == b'hvcC']
        if not conf:
            raise NonGere('paramètres absents')
        images.append((t[conf[0][1]:conf[0][2]], b''.join(t[base + o:base + o + n] for o, n in l)))
    return images


def verifier(p):
    """Renvoie la liste des erreurs de décodage (vide si tout va bien)."""
    with open(p, 'rb') as f:
        t = f.read()
    try:
        images = _morceaux(t)
    except (IndexError, struct.error):
        raise NonGere('structure inattendue') from None
    if not images:
        raise NonGere('pas d’image HEVC')
    par_conf = {}
    for conf, d in images:
        par_conf.setdefault(conf, []).append(d)
    erreurs = []
    for conf, l in par_conf.items():
        tete, k = _hvcc(conf)
        flux = bytearray()
        for d in l:
            flux += tete
            a = 0
            while a < len(d):
                n = int.from_bytes(d[a:a + k], 'big')
                if not n or a + k + n > len(d):
                    erreurs.append('découpage abîmé')
                    break
                nal = d[a + k:a + k + n].rstrip(b'\0')
                # ces suites sont interdites dans une image HEVC : zone effacée ou écrasée
                if any(x in nal for x in (b'\0\0\0', b'\0\0\1', b'\0\0\2')):
                    erreurs.append('zone effacée')
                flux += b'\0\0\0\1' + d[a + k:a + k + n]
                a += k + n
        r = subprocess.run(['ffmpeg', '-v', 'error', '-err_detect', 'crccheck+bitstream+buffer+careful',
                            '-f', 'hevc', '-i', '-', '-fps_mode', 'passthrough', '-f', 'framecrc', '-'],
                           input=bytes(flux), stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=600)
        erreurs += [x for x in r.stderr.decode('utf-8', 'replace').splitlines() if x.strip()]
        n = sum(not x.startswith(b'#') for x in r.stdout.splitlines())
        if n < len(l):
            erreurs.append(f'{len(l) - n} morceau(x) illisible(s)')
    return erreurs
