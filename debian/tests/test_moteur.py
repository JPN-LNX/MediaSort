import datetime as dt, hashlib, os, shutil, subprocess, sys, tempfile, time, zipfile
T=tempfile.mkdtemp(prefix='ms'); os.environ['XDG_DATA_HOME']=T+'/data'; os.environ['TZ']='Europe/Paris'; time.tzset()
sys.path.insert(0, os.environ.get('MS', os.path.expanduser('~/w/src')))
from PIL import Image
from mediasort import core, dates, rangement, sauvegarde, abimes, doublons
N=[0,0]
def ok(n,c,info=''):
    N[0 if c else 1]+=1
    if not c: print('ECHEC',n,info)
def sha(p): return hashlib.sha256(open(p,'rb').read()).hexdigest()
def etat(r): return {os.path.relpath(os.path.join(d,n),r):(sha(os.path.join(d,n)),os.stat(os.path.join(d,n)).st_mtime_ns) for d,_,l in os.walk(r) for n in l}
def dirs(r): return sorted(os.path.relpath(d,r) for d,_,_ in os.walk(r))
def img(p,g=0,sz=(640,480),**k):
    os.makedirs(os.path.dirname(p),exist_ok=True)
    im=Image.effect_noise(sz,60).convert('RGB'); im.paste((g*7%255,g*31%255,99),(g*9%400,20,g*9%400+150,200)); im.save(p,**k)
def et(*a): subprocess.run(['exiftool','-q','-q','-overwrite_original',*a],check=True)
R=T+'/Famille'
M=R+'/Italie août 2004'
for i in range(3):
    p=f'{M}/P1000{i}.jpg'; img(p,i); et('-Make=Panasonic','-Model=DMC-FZ10',f'-DateTimeOriginal=2004:01:0{i+1} 10:0{i}:00',f'-CreateDate=2004:01:0{i+1} 10:0{i}:00','-GPSLatitude=45.4642','-GPSLatitudeRef=N','-GPSLongitude=9.19','-GPSLongitudeRef=E',p)
p=R+'/Alpes février 2020/a.jpg'; img(p,9); et('-DateTimeOriginal=2020:02:11 09:00:00','-XMP-photoshop:DateCreated=2020:02:11 09:00:00','-IPTC:DateCreated=2020:02:11','-GPSLatitude=33.86','-GPSLatitudeRef=S','-GPSLongitude=151.2','-GPSLongitudeRef=E',p)
open(p+'.xmp','w').write('<x/>')
img(R+'/les cousins 1984.jpg',11); et('-Model=EPSON Scan','-DateTimeOriginal=2015:03:03 10:00:00',R+'/les cousins 1984.jpg')
img(R+'/IMG-20190714-WA0001.jpg',12)
for e in 'png','gif','tif','webp','bmp': img(f'{R}/divers/2018-05-06_10-11-12.{e}',13)
open(R+'/notes été.txt','w').write('bonjour')
for e in 'mp4','mov','avi': subprocess.run(['ffmpeg','-v','error','-f','lavfi','-i','testsrc=s=320x240:d=9','-f','lavfi','-i','sine=d=9','-g','10',f'{R}/film_2017-07-01_12-00-00.{e}'],check=True)
et('-api','QuickTimeUTC=1','-CreateDate=2017:07:01 09:00:00',R+'/film_2017-07-01_12-00-00.mp4')
for d,_,l in os.walk(R):
    for n in l: os.utime(os.path.join(d,n),(1516500000,1516500000))
av,dav=etat(R),dirs(R)
pix={k:hashlib.md5(Image.open(R+'/'+k).tobytes()).digest() for k in av if k.lower().endswith(('jpg','png','gif','tif','webp'))}
L=core.analyser(R); core.planifier(L); by=lambda n:next(f for f in L if f.nom==n)
f=by('P10000.jpg'); ok('gps',f.lieu=='Milan, Italie',f.lieu); ok('sud',by('a.jpg').ville=='Sydney',(by('a.jpg').gps,by('a.jpg').ville)); ok('dossier','DOSSIER' in f.anomalies)
ok('{ville}',core.composer(by('a.jpg'),'{date}_{ville}')=='2020-02-11_Sydney.jpg')
# correction Milan
mil=[by(f'P1000{i}.jpg') for i in range(3)]; b=mil[0].prise
for x in mil: x.manuelle=core.Moment(dt.datetime(2004,8,15,14,0,0)+(x.prise-b)); core.evaluer(x)
sc=by('les cousins 1984.jpg'); ok('annee non ecrite',dates.date_a_ecrire(sc) is None)
sc.manuelle=core.Moment(dt.datetime(1984,7,1),'jour'); core.evaluer(sc)
n,m,e=dates.appliquer(L); print('dates',n,m,e)
ok('erreurs avi bmp',len(e)==2 and all('ne permet pas' in x for x in e),e)
L2=core.analyser(R); by2=lambda n:next(f for f in L2 if f.nom==n)
for i in range(3):
    x=by2(f'P1000{i}.jpg'); ok('milan',x.prise==mil[i].prise and x.prise.month==8 and not x.anomalies,(x.prise,x.anomalies))
x=by2('les cousins 1984.jpg'); ok('scan',x.prise==dt.datetime(1984,7,1,12) and x.secondaire.year==2015 and 'SCAN' not in x.anomalies and 'SECONDAIRE' not in x.anomalies,(x.prise,x.secondaire,x.anomalies))
for q in 'png','gif','tif','webp','mov': 
    x=by2(('film_2017-07-01_12-00-00.' if q=='mov' else '2018-05-06_10-11-12.')+q); ok('format '+q,x.prise and x.prise==x.du_nom.d==x.modif,(x.prise,x.modif))
ok('mp4 inchange (date interne fiable ou nom)',by2('film_2017-07-01_12-00-00.mp4').prise is not None)
ok('avi mtime',by2('film_2017-07-01_12-00-00.avi').modif==dt.datetime(2017,7,1,12))
ok('pixels',all(hashlib.md5(Image.open(R+'/'+k).tobytes()).digest()==v for k,v in pix.items()))
r=subprocess.run(['exiftool','-s3','-XMP-photoshop:DateCreated',R+'/Alpes février 2020/a.jpg'],capture_output=True,text=True).stdout; ok('xmp',r.startswith('2020:02:11'),r)
# rangement par-dessus, puis double annulation
P=rangement.planifier(L2,R,rangement.MODELES[0][1],R); c={e.fichier.nom:(os.path.relpath(e.cible,R) if e.cible else e.etat) for e in P}
ok('italie',c['P10000.jpg']=='2004/2004-08 Italie/P10000.jpg',c['P10000.jpg']); ok('alpes',c['a.jpg']=='2020/2020-02 Alpes/a.jpg',c['a.jpg']); ok('racine sans evt',c['IMG-20190714-WA0001.jpg']=='2019/2019-07/IMG-20190714-WA0001.jpg',c['IMG-20190714-WA0001.jpg'])
milieu,dm=etat(R),dirs(R)
n,e=rangement.appliquer(P,R,True); print('ranges',n,e); ok('range sans erreur',not e)
ok('rien perdu',sorted(milieu.values())==sorted(etat(R).values())); ok('xmp suit',os.path.exists(R+'/2020/2020-02 Alpes/a.jpg.xmp')); ok('vides retires',not os.path.exists(M))
L3=core.analyser(R); P3=rangement.planifier(L3,R,rangement.MODELES[0][1],R); ok('idempotent',all(e.etat in('en_place','sans_date') for e in P3),[(e.fichier.nom,e.cible) for e in P3 if e.etat=='deplacer'])
n,e=core.annuler(core.dernier_journal()); ok('annule rangement',not e and etat(R)==milieu and dirs(R)==dm,(n,e))
n,e=core.annuler(core.dernier_journal()); ok('annule dates au bit pres',not e and etat(R)==av and dirs(R)==dav,(n,e)); ok('coffre vide',not dates.poids_originaux()); ok('plus de journal',core.dernier_journal() is None)
# annulation refusee si modifie depuis
L=core.analyser(R); x=[f for f in L if f.nom=='IMG-20190714-WA0001.jpg']; dates.appliquer(x); et('-Artist=moi',x[0].chemin); s=sha(x[0].chemin); n,e=core.annuler(core.dernier_journal()); ok('modifie depuis respecte',sha(x[0].chemin)==s and e and dates.poids_originaux(),e)
# collisions
os.makedirs(R+'/2019/2019-07'); img(R+'/2019/2019-07/IMG-20190714-WA0001.jpg',40)
P=rangement.planifier(x,R,'{annee}/{annee}-{mois}',R); ok('collision suffixe',P[0].cible.endswith('WA0001-2.jpg'))
shutil.copy2(x[0].chemin,R+'/2019/2019-07/IMG-20190714-WA0001.jpg'); P=rangement.planifier(x,R,'{annee}/{annee}-{mois}',R); ok('collision identique',P[0].etat=='deja')
ok('annee seule',rangement.dossier_cible(sc.__class__(R+'/a.jpg',R,retenue=core.Moment(dt.datetime(1984,1,1),'annee')),'{annee}/{annee}-{mois}',R,R)==R+'/1984')
# entre deux disques
if os.path.isdir('/dev/shm') and os.stat('/dev/shm').st_dev!=os.stat(R).st_dev:
    D=tempfile.mkdtemp(dir='/dev/shm'); a=etat(R); P=rangement.planifier(core.analyser(R),D,'{annee}',R); n,e=rangement.appliquer(P,R); ok('autre disque',n and not e and not [q for d,_,l in os.walk(D) for q in l if q.startswith('.media')],e); n,e=core.annuler(core.dernier_journal()); ok('annule autre disque',not e and etat(R)==a,e); shutil.rmtree(D)
else: print('pas de second disque')
# sauvegarde
S=T+'/sauv'; shutil.copytree(R,S); b=sauvegarde.comparer(R,S); ok('sauv complete',b.ok==b.total>0 and not(b.absents or b.differents or b.ailleurs or b.illisibles))
open(R+'/.cache','w').write('zz'); os.remove(S+'/notes été.txt'); os.rename(S+'/les cousins 1984.jpg',S+'/x.jpg'); q=S+'/divers/2018-05-06_10-11-12.png'; t=bytearray(open(q,'rb').read()); t[len(t)//2]^=255; open(q,'wb').write(t); os.symlink('/etc/hosts',R+'/lien'); open(R+'/vide','w')
b=sauvegarde.comparer(R,S); bn=lambda l:sorted(map(os.path.basename,l)); ok('sauv',bn(b.absents)==['.cache','notes été.txt','vide'] and bn(b.differents)==['2018-05-06_10-11-12.png'] and [os.path.basename(z[1]) for z in b.ailleurs]==['x.jpg'] and len(b.ignores)==1,b)
for bad in (R,R+'/divers'):
    try: sauvegarde.comparer(R,bad); ok('refus',0)
    except ValueError: ok('refus',1)
# abimes
A=T+'/ab'; shutil.copytree(R,A); r,c=abimes.chercher(A); ok('aucun faux positif',[x[0] for x in r]==[A+'/vide'],r)
B=T+'/ab2'; os.makedirs(B); J=R+'/IMG-20190714-WA0001.jpg'; t=open(J,'rb').read(); open(B+'/tronque.jpg','wb').write(t[:len(t)//2]); open(B+'/zeros.jpg','wb').write(t[:len(t)//2]+bytes(len(t)-len(t)//2)); open(B+'/tout0.jpg','wb').write(bytes(9999)); open(B+'/html.jpg','w').write('<html>'*50)
for e in 'png','webp','gif','tif': t=open(f'{R}/divers/2018-05-06_10-11-12.{e}','rb').read(); open(f'{B}/t.{e}','wb').write(t[:len(t)//2])
for e in 'mp4','mov','avi': t=open(f'{R}/film_2017-07-01_12-00-00.{e}','rb').read(); open(f'{B}/v.{e}','wb').write(t[:len(t)//2])
subprocess.run(['ffmpeg','-v','error','-i',f'{R}/film_2017-07-01_12-00-00.mp4','-c','copy','-movflags','faststart',B+'/fs0.mp4'],check=True); t=open(B+'/fs0.mp4','rb').read(); os.remove(B+'/fs0.mp4'); open(B+'/fs.mp4','wb').write(t[:len(t)*2//3])
with zipfile.ZipFile(B+'/z.zip','w') as z: z.writestr('a','salut'*999)
t=bytearray(open(B+'/z.zip','rb').read()); t[900]^=255; open(B+'/z.zip','wb').write(t); open(B+'/p.pdf','wb').write(b'%PDF-1.4 abc')
r,c=abimes.chercher(B); vus={os.path.basename(x[0]) for x in r}; ok('abimes tous vus',vus==set(os.listdir(B)),set(os.listdir(B))-vus); print({os.path.basename(x[0]):x[1:] for x in r})
r,c=abimes.chercher(A,True); ok('complet sans faux positif',len(r)==1,r)
# doublons tous types
Dd=T+'/dbl'; os.makedirs(Dd+'/s')
for n,t in ('a.pdf',b'P'*5000),('a.mp3',b'M'*9000),('a.zip',b'Z'*7000),('a.py',b'Y'*300),('sansext',b'Q'*400): open(f'{Dd}/{n}','wb').write(t); open(f'{Dd}/s/autre-{n}','wb').write(t)
g=doublons.identiques(core.lister(Dd)); ok('doublons tous types',len(g)==5 and [doublons.gain(z) for z in g]==[9000,7000,5000,400,300],g); ok('types',[doublons.type_de(z.chemins[0]) for z in g]==['Musique et sons','Archives','Documents','Autres fichiers','Autres fichiers'])
# reprise des journaux ChronoTri
shutil.rmtree(T+'/data/mediasort'); os.makedirs(T+'/data/chronotri/journaux'); os.rename(R+'/les cousins 1984.jpg',R+'/n.jpg')
import json; open(T+'/data/chronotri/journaux/2026-12-23_08-00-00-000000.jsonl','w').write(json.dumps({'de':R+'/les cousins 1984.jpg','vers':R+'/n.jpg'})+'\n'); core.migrer(); j=core.dernier_journal(); ok('titre ancien',core.titre_journal(core.lire_journal(j))=='Renommage de 1 fichier(s)'); n,e=core.annuler(j); ok('journal 1.1 repris',n==1 and not e)
# renommage
L=core.analyser(R); core.planifier(L); a=etat(R)
for f in L: f.coche=bool(f.nouveau)
n,e,j=core.appliquer(L); ok('renommage',n and not e,e); n2,e=core.annuler(j); ok('renommage annule',etat(R)==a and not e,(n,n2,e))
shutil.rmtree(T); print(N[0],'reussis,',N[1],'echecs')
