import datetime as dt, hashlib, os, shutil, sys, tempfile
T=tempfile.mkdtemp(prefix='m22'); os.environ['XDG_DATA_HOME']=T+'/d'; sys.path.insert(0,os.environ.get('MS',os.path.expanduser('~/w/src'))); os.environ['QT_QPA_PLATFORM']='offscreen'
from PIL import Image, ImageFilter
from PyQt5.QtGui import QGuiApplication; app=QGuiApplication([])
from mediasort import core, abimes, doublons, bilan
N=[0,0]
def ok(n,c,i=''):
    N[0 if c else 1]+=1
    if not c: print('ECHEC',n,i)
D=dt.datetime
def F(nom,d,ap='X',dos='/a/s',**k):
    f=core.Fichier(f'{dos}/{nom}','/',modif=d,prise=d,appareil=ap,**k); core.evaluer(f); return f
def serie(ds,**k):
    l=[F(f'IMG_{100+i}.jpg',d,**k) for i,d in enumerate(ds)]; core.voisinage(l); return [f for f in l if 'VOISINS' in f.anomalies],l
b=[D(2012,7,14,10,i) for i in range(9)]
v,l=serie(b[:4]+[D(2004,1,1)]+b[5:]); ok('intrus',len(v)==1 and v[0] is l[4] and v[0].estimee.texte()=='14/07/2012' and v[0].retenue is None and v[0].gravite==3,[f.nom for f in v])
ok('serie saine',not serie(b)[0]); ok('bord ignore',not serie([D(2004,1,1)]+b[1:])[0]); ok('dossier confirme',not serie(b[:4]+[D(2004,1,1)]+b[5:],dos='/a/janvier 2004')[0])
c=[D(2004,1,1)]*0+[D(2010,1,1)]*5+[D(2012,1,1)]*5; ok('deux epoques',not serie(c)[0]); ok('espace regulier',not serie([D(2012,1,1)+dt.timedelta(days=40*i) for i in range(12)])[0])
l=[F(f'IMG_{100+i}.jpg',b[i],ap='XY'[i%2]) for i in range(8)]; core.voisinage(l); ok('deux appareils',not any('VOISINS' in f.anomalies for f in l))
m=b[:4]+[D(2004,1,1)]+[x+dt.timedelta(days=5) for x in b[5:]]; v,_=serie(m); ok('mois propose',v and v[0].estimee.p=='mois')
v,l=serie(b[:4]+[D(2004,1,1)]+b[5:]); v[0].manuelle=v[0].estimee; core.evaluer(v[0]); core.voisinage(l); ok('manuelle gardee',v[0].retenue is v[0].manuelle)
# abimes sur vraies photos publiques
G=os.path.expanduser('~/w/dl/'); X=G+'exif/exif-samples-master'; H=G+'heic/pillow_heif-master/tests/images/heif_other'
import glob
av={p:os.stat(p).st_mtime_ns for p in glob.glob(G+'raw/*')}
r,c=abimes.chercher(X); print('exif-samples',c,[(os.path.basename(x[0]),x[1],x[2]) for x in r])
r2,c2=abimes.chercher(G+'raw'); ok('raw sains',c2['ok']==2,(r2,c2)); ok('rien ecrit a cote des raw',av=={p:os.stat(p).st_mtime_ns for p in glob.glob(G+'raw/*')})
B=T+'/b'; os.makedirs(B)
def casse(src,n,f):
    t=open(src,'rb').read(); open(f'{B}/{n}','wb').write(f(t))
z=lambda t:t[:len(t)//2]+bytes(4096)+t[len(t)//2+4096:]; k=lambda t:t[:len(t)*2//3]
pj=max((p for p in glob.glob(X+'/jpg/**/*.jpg',recursive=True)),key=os.path.getsize)
for s,e in ((pj,'jpg'),(H+'/pug.heic','heic'),(G+'raw/a.nef','nef'),(G+'raw/b.cr2','cr2')): casse(s,'zone.'+e,z); casse(s,'coupe.'+e,k)
shutil.copy(H+'/pug.heic',B+'/vrai_heic.jpg'); r,c=abimes.chercher(B); vus={os.path.basename(x[0]):x[1:] for x in r}; print(vus); ok('8 abimes, heic en jpg sain',len(vus)==8 and 'vrai_heic.jpg' not in vus,vus)
ok('raw sans outil',(lambda s:(setattr(abimes,'_programme',lambda n:None),abimes.verifier(G+'raw/a.nef')[0]=='inconnu',setattr(abimes,'_programme',s))[1])(abimes._programme))
# proposition
P=T+'/p'; os.makedirs(P); im=Image.open(pj).convert('RGB'); im.thumbnail((1600,1600)); im.save(P+'/net.jpg',quality=85); im.filter(ImageFilter.GaussianBlur(3)).save(P+'/flou.jpg',quality=98); im.resize((im.width//2,im.height//2)).save(P+'/petite.jpg',quality=95)
g=doublons.semblables(core.lister(P)); ok('la plus nette',len(g)==1 and len(g[0].chemins)==3 and g[0].chemins[0].endswith('/net.jpg') and g[0].raison=='la plus nette',g)
im.save(P+'/lourde.jpg',quality=97); os.remove(P+'/flou.jpg'); g=doublons.semblables(core.lister(P)); ok('la moins compressee',g[0].chemins[0].endswith('lourde.jpg') and 'compress' in g[0].raison,g)
os.remove(P+'/lourde.jpg'); g=doublons.semblables(core.lister(P)); ok('la plus grande',g[0].raison=='la plus grande',g)
shutil.rmtree(P); os.makedirs(P); im.save(P+'/bonne.jpg',quality=90)
import random; random.seed(5); t0=open(P+'/bonne.jpg','rb').read(); mieux=None
for i in range(12):
    t=bytearray(t0)
    for _ in range(3): m=random.randrange(len(t)//3,len(t)*9//10); t[m:m+16]=random.randbytes(16)
    open(P+'/brouillee.jpg','wb').write(t); n=doublons.nettete(P+'/brouillee.jpg')
    if mieux is None or n>mieux[0]: mieux=n,bytes(t)
open(P+'/brouillee.jpg','wb').write(mieux[1]); print('nettete brouillee/bonne',mieux[0]/doublons.nettete(P+'/bonne.jpg'))
g=doublons.proposer([P+'/brouillee.jpg',P+'/bonne.jpg']); ok('abimee jamais proposee',g.chemins[0].endswith('/bonne.jpg') and g.raison=='la seule en bon état' and len(g.abimes)==1,g)
# zeros au milieu, toutes sous-resolutions ; images unies optimisees saines
bruit=Image.effect_noise((1200,900),40); src=Image.merge('RGB',(bruit,im.convert('L').resize((1200,900)),bruit)); rate=0
for sub in (0,1,2):
    for _ in range(10):
        src.save(P+'/z.jpg',quality=85,subsampling=sub); t=bytearray(open(P+'/z.jpg','rb').read()); m=random.randrange(len(t)//4,len(t)*3//4)//512*512; t[m:m+512]=bytes(512); open(P+'/z.jpg','wb').write(t); rate+=abimes.verifier(P+'/z.jpg')[0]=='ok'
ok('secteurs effaces tous vus',rate==0,rate)
for c in ((0,0,0),(255,255,255),(90,120,200)):
    for o in (0,1):
        for pr in (0,1): Image.new('RGB',(3000,2000),c).save(P+'/uni.jpg',optimize=o,progressive=pr); ok('image unie saine',abimes.verifier(P+'/uni.jpg')[0]=='ok',(c,o,pr))
# rafales : meme scene decalee, a quelques secondes ; pas si l'heure est eloignee
import subprocess; shutil.rmtree(P); os.makedirs(P); gd=src.resize((1200,900)); base=Image.open(pj).convert('RGB').resize((1400,1000))
for i,(dx,s) in enumerate(((0,0),(20,4),(40,9),(60,50))):
    base.crop((dx,dx//2,dx+1000,dx//2+800)).save(f'{P}/r{i}.jpg',quality=90); subprocess.run(['exiftool','-q','-q','-overwrite_original','-Make=A','-Model=B',f'-DateTimeOriginal=2020:02:13 15:37:{s:02}',f'{P}/r{i}.jpg'])
g=doublons.semblables(core.lister(P)); ok('rafale de 3',len(g)==1 and sorted(map(os.path.basename,g[0].chemins))==['r0.jpg','r1.jpg','r2.jpg'],([(x.chemins) for x in g],[bin(doublons.signature(P+'/r0.jpg')[0]^doublons.signature(f'{P}/r{i}.jpg')[0]).count('1') for i in (1,2,3)]))
R=bilan.Resultat([doublons.Groupe('identiques',[P+'/net.jpg','/n/existe/pas'])],[('/n','abime','x')],{'abime':1,'ok':3}).sans_les_retires(); ok('bilan nettoye',not R.groupes and not R.abimes and R.compte['abime']==0)
shutil.rmtree(T); print(N[0],'reussis,',N[1],'echecs')
