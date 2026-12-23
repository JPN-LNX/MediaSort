# vraies photos publiques de nombreux appareils : dates, rangement, renommage, puis tout annuler
import hashlib, os, shutil, sys, tempfile, collections
T=tempfile.mkdtemp(prefix='reel'); os.environ['XDG_DATA_HOME']=T+'/d'; sys.path.insert(0,os.environ.get('MS',os.path.expanduser('~/w/src')))
from mediasort import core, dates, rangement
from PIL import Image
import datetime as dt
R=T+'/R'; shutil.copytree(os.path.expanduser('~/w/dl/exif/exif-samples-master'),R); shutil.copytree(os.path.expanduser('~/w/dl/raw'),R+'/raw')
et=lambda:{os.path.relpath(os.path.join(d,n),R):(hashlib.sha256(open(os.path.join(d,n),'rb').read()).hexdigest(),os.stat(os.path.join(d,n)).st_mtime_ns) for d,_,l in os.walk(R) for n in l}
A=et(); L=core.analyser(R); core.voisinage(L); core.planifier(L); M=[f for f in L if f.media]; print(len(M),'photos,',sum(bool(f.prise) for f in M),'datees,',sum(bool(f.gps) for f in M),'avec lieu,',collections.Counter(a for f in M for a in f.anomalies))
print('lieux',[(f.nom,f.lieu) for f in M if f.gps][:6])
for f in M: f.manuelle=core.Moment(dt.datetime(2015,5,5,12,30,1)); core.evaluer(f)
def px(p):
    try: return hashlib.md5(Image.open(p).tobytes()).hexdigest()
    except Exception: return None
a={f.chemin:px(f.chemin) for f in M}; n,m,e=dates.appliquer(M); print('ecrites',n,m,'refus',len(e)); print('\n'.join(e[:12])); print('pixels changes',sum(px(p)!=v for p,v in a.items()))
P=rangement.planifier(core.analyser(R),R,'{annee}/{annee}-{mois}',R); print('range',rangement.appliquer(P,R,True))
L=core.analyser(R); core.planifier(L)
for f in L: f.coche=bool(f.nouveau)
n,e,_=core.appliquer(L); print('renommes',n,e)
for i in range(3): print('annule',core.annuler(core.dernier_journal()))
print('RETOUR EXACT' if et()==A else 'ECHEC retour'); shutil.rmtree(T)
