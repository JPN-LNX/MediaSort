import json, gzip, sys, collections
D='/home/user/w/dl/' if False else sys.argv[1]
b=open(D+'/cities/package/cities.pbf','rb').read()
def vi(p):
    r=s=0
    while True:
        c=b[p]; p+=1; r|=(c&127)<<s; s+=7
        if c<128: return r,p
z=lambda n:(n>>1)^-(n&1)
p=0; la=lo=0; out=[]; codes=collections.Counter()
while p<len(b):
    # readMessage at top level: length-delimited without a tag
    n,p=vi(p); e=p+n; c={}
    while p<e:
        k,p=vi(p); t,w=k>>3,k&7
        if w==0: v,p=vi(p)
        elif w==2:
            l,p=vi(p); v=b[p:p+l].decode(); p+=l
        else: raise SystemExit((t,w))
        if t==10: lo+=z(v); c['lo']=lo/1e5
        elif t==11: la+=z(v); c['la']=la/1e5
        else: c[t]=v
    out.append((c.get(2,''),c.get(3,''),c.get(4,''),c.get(7,''),c.get(9,0),c.get('la'),c.get('lo')))
for o in out: codes[o[3]]+=1
print(len(out),codes)
for q in ('Milan','Venice','Roma','Rome','Florence','London','Brussels','Lyon','Paris','Geneva','Barcelona'): print([o for o in out if o[0]==q][:2])
if len(sys.argv)>2:
    pass
S=sys.argv[2]
FR={('Venice','IT'):'Venise',('Florence','IT'):'Florence',('Turin','IT'):'Turin',('Naples','IT'):'Naples',('Genoa','IT'):'Gênes',('Bologna','IT'):'Bologne',('Padova','IT'):'Padoue',('Verona','IT'):'Vérone',('Siena','IT'):'Sienne',('Pisa','IT'):'Pise',('Palermo','IT'):'Palerme',('Syracuse','IT'):'Syracuse',('Siracusa','IT'):'Syracuse',('Catania','IT'):'Catane',('Bergamo','IT'):'Bergame',('Mantova','IT'):'Mantoue',('Trieste','IT'):'Trieste',
('London','GB'):'Londres',('Edinburgh','GB'):'Édimbourg',('Dover','GB'):'Douvres',('Canterbury','GB'):'Cantorbéry',('Brussels','BE'):'Bruxelles',('Brugge','BE'):'Bruges',('Gent','BE'):'Gand',('Antwerpen','BE'):'Anvers',('Antwerp','BE'):'Anvers',('Oostende','BE'):'Ostende',('Leuven','BE'):'Louvain',('Geneva','CH'):'Genève',('Genève','CH'):'Genève',('Bern','CH'):'Berne',('Basel','CH'):'Bâle',('Luzern','CH'):'Lucerne',
('Barcelona','ES'):'Barcelone',('Sevilla','ES'):'Séville',('Granada','ES'):'Grenade',('Córdoba','ES'):'Cordoue',('Valencia','ES'):'Valence',('Zaragoza','ES'):'Saragosse',('Cadiz','ES'):'Cadix',('Cádiz','ES'):'Cadix',('Lisbon','PT'):'Lisbonne',
('Munich','DE'):'Munich',('Köln','DE'):'Cologne',('Hamburg','DE'):'Hambourg',('Frankfurt am Main','DE'):'Francfort',('Dresden','DE'):'Dresde',('Aachen','DE'):'Aix-la-Chapelle',('Trier','DE'):'Trèves',('Freiburg','DE'):'Fribourg-en-Brisgau',('Nürnberg','DE'):'Nuremberg',('Regensburg','DE'):'Ratisbonne',('Mainz','DE'):'Mayence',
('Vienna','AT'):'Vienne',('Salzburg','AT'):'Salzbourg',('Prague','CZ'):'Prague',('Warsaw','PL'):'Varsovie',('Kraków','PL'):'Cracovie',('Athens','GR'):'Athènes',('Copenhagen','DK'):'Copenhague',('The Hague','NL'):'La Haye',('Moscow','RU'):'Moscou',('Saint Petersburg','RU'):'Saint-Pétersbourg',('Bucharest','RO'):'Bucarest',('Kyiv','UA'):'Kiev',('Cairo','EG'):'Le Caire',('Alexandria','EG'):'Alexandrie',('Algiers','DZ'):'Alger',('Tangier','MA'):'Tanger',('Marrakesh','MA'):'Marrakech',('Fes','MA'):'Fès',('Beijing','CN'):'Pékin',('Seoul','KR'):'Séoul',('New Delhi','IN'):'New Delhi',('Mexico City','MX'):'Mexico',('Havana','CU'):'La Havane',('New York City','US'):'New York',('New Orleans','US'):'La Nouvelle-Orléans',('Philadelphia','US'):'Philadelphie',('Québec','CA'):'Québec',('Montréal','CA'):'Montréal',('Jerusalem','IL'):'Jérusalem',('Singapore','SG'):'Singapour'}
vu=set(); L=[]
for n,cc,alt,fc,pop,la,lo in out:
    if fc in('PPLX','PPLH','PPLQ','PPLW','PPLCH') or not n: continue
    k=(n,cc); 
    if k in FR: vu.add(k)
    L.append((-pop,FR.get(k,n) if pop>15000 else n,cc,la,lo))
L.sort()
print('sans correspondance',set(FR)-vu, len(L))
def gz(n,s):
    with open(S+'/'+n,'wb') as f, gzip.GzipFile('', 'wb', 9, f, mtime=0) as g: g.write(s.encode())
gz('villes.tsv.gz',''.join(f'{n}\t{c}\t{la:.4f}\t{lo:.4f}\t{-p}\n' for p,n,c,la,lo in L))
d=json.load(open(D+'/atlas/package/countries-50m.json')); sx,sy=d['transform']['scale']; tx,ty=d['transform']['translate']
A=[]
for a in d['arcs']:
    x=y=0; r=[]
    for dx,dy in a: x+=dx;y+=dy; r.append((round(x*sx+tx,3),round(y*sy+ty,3)))
    A.append(r)
def ring(ids):
    r=[]
    for i in ids:
        a=A[i] if i>=0 else A[~i][::-1]
        r+=a[1:] if r else a
    return [v for q in r for v in q]
fr=json.load(open(D+'/iso/package/langs/fr.json'))['countries']
fr={k:(v[0] if isinstance(v,list) else v) for k,v in fr.items()}
num={c[2]:c[0] for c in json.load(open(D+'/iso/package/codes.json'))}
P=[]
for g in d['objects']['countries']['geometries']:
    if not g.get('arcs'): continue
    ps=[g['arcs']] if g['type']=='Polygon' else g['arcs']
    c=num.get(g.get('id'),'')
    P.append([c,fr.get(c,g['properties']['name']),[ring(r) for q in ps for r in q]])
gz('pays.json.gz',json.dumps({'noms':fr,'contours':P},ensure_ascii=False,separators=(',',':')))
