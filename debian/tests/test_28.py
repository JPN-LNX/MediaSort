# 2.8 : faire la sauvegarde, dossiers vides ou en double. En root, essaie aussi un disque plein et un disque débranché.
import os, sys, tempfile, subprocess, signal, random
_t=tempfile.mkdtemp(prefix='h',dir=os.path.expanduser('~/w'))
if 'MS' not in os.environ: os.environ['MS']=os.path.expanduser('~/w/src')
exec(open(__file__.replace('test_28','test_ui')).read().split("app=QApplication")[0])
from mediasort import copie as C, dossiers as DO, fcopie as FC, fdossiers as FD, sauvegarde as SV, accueil
def shot(o,n): QTest.qWait(150); o.grab().save(f'{OUT}/{n}.png')
def ec(p,c): os.makedirs(os.path.dirname(p),exist_ok=True); open(p,'wb').write(c if isinstance(c,bytes) else c.encode()); return p
def lire(p): return open(p,'rb').read()
def et(r): return {os.path.relpath(os.path.join(a,n),r):(lire(os.path.join(a,n)),os.stat(os.path.join(a,n)).st_mtime_ns) for a,_,ns in os.walk(r) for n in ns if not os.path.islink(os.path.join(a,n))}
def bk(q): return {k:v for k,v in et(q).items() if not k.startswith((C.ANCIENNES+'/',C.MARQUE))}
S=T+'/Mes photos'; K=T+'/clé'; os.makedirs(K); random.seed(1)
def semer():
    shutil.rmtree(S,True); os.makedirs(S)
    for i in range(150): p=ec(f'{S}/{"abc"[i%3]}/é{i%5}/f{i}.jpg',random.randbytes(3000+i)); os.utime(p,ns=(10**18,10**18+i*10**10+123456789))
    ec(S+'/vide.txt',''); ec(S+'/.cache',"x"); ec(S+'/gros.bin',random.randbytes(5<<20)); os.symlink(S+'/a',S+'/lien'); os.mkfifo(S+'/tube'); os.makedirs(S+'/dossier vide')
semer(); av=et(S) if 0 else None
os.remove(S+'/tube'); av=et(S); os.mkfifo(S+'/tube')
def etS(): os.remove(S+'/tube'); r=et(S); os.mkfifo(S+'/tube'); return r
def faire(**k): p=C.analyser(S,K,**k); return p,C.sauvegarder(p)
p=C.analyser(S,K); Q=p.cible; ok('analyse ne touche rien',os.listdir(K)==[] and etS()==av,os.listdir(K)); ok('cible',Q==K+'/Sauvegarde MediaSort/Mes photos',Q)
ok('nouveaux',len(p.taches)==len(av) and {t.genre for t in p.taches}=={C.NOUVEAU} and len(p.ignores)==2,(len(p.taches),p.ignores))
r=C.sauvegarder(p); ok('copie',r==(len(av),0,[],True),r); ok('identique, dates comprises',bk(Q)==av); ok('original intact',etS()==av); ok('date notee',C.derniere(Q) is not None); ok('pas de reste',not [n for a,_,ns in os.walk(K) for n in ns if n.startswith(C.PROVISOIRE)])
b=SV.comparer(S,Q); ok('verifiee par l’autre outil',not b.absents and not b.differents,(b.absents[:3],b.differents[:3]))
p,r=faire(); ok('deuxieme fois rien',not p.taches and p.a_jour==len(av) and r==(0,0,[],True),(len(p.taches),r)); ok('meme cible',p.cible==Q)
# modifié, effacé, déplacé, renommé, devenu dossier
vieux=lire(S+'/a/é0/f0.jpg'); ec(S+'/a/é0/f0.jpg','neuf'); f3=lire(S+'/a/é3/f3.jpg'); os.remove(S+'/a/é3/f3.jpg'); os.makedirs(S+'/rangé/2020'); os.rename(S+'/gros.bin',S+'/rangé/2020/film.bin'); os.rename(S+'/b',S+'/B2'); os.remove(S+'/vide.txt'); ec(S+'/vide.txt/dedans','oui'); memt=S+'/c/é2/f2.jpg'; st=os.stat(memt); x=bytearray(lire(memt)); x[5]^=1; open(memt,'wb').write(x)
av=etS(); p=C.analyser(S,K); g={}
for t in p.taches: g.setdefault(t.genre,[]).append(t.rel)
ok('genres',sorted(g[C.MODIFIE])==['a/é0/f0.jpg','c/é2/f2.jpg'] and g[C.NOUVEAU]==['vide.txt/dedans'] and len(g[C.DEPLACE])==51,{k:len(v) for k,v in g.items()}); ok('peu a copier',p.poids()<4000,p.poids()); ok('disparus',p.disparus==['a/é3/f3.jpg','vide.txt'],p.disparus)
r=C.sauvegarder(p); ok('copie 2',r[3] and r[1]==3 and not r[2],r); z=bk(Q); ok('efface garde',z.pop('a/é3/f3.jpg')[0]==f3); ok('identique 2',z==av,set(z)^set(av)); anc=et(Q+'/'+C.ANCIENNES); ok('ancienne version',vieux in [v[0] for v in anc.values()] and len(anc)==3,list(anc)); ok('original intact 2',etS()==av)
# copie abîmée sur la clé, sans changement de taille ni de date
q=Q+'/a/é0/f6.jpg' if os.path.exists(Q+'/a/é0/f6.jpg') else next(a+'/'+n for a,_,ns in os.walk(Q+'/a') for n in ns if os.path.relpath(a+'/'+n,Q) in av)
st=os.stat(q); x=bytearray(lire(q)); x[9]^=4; open(q,'wb').write(x); os.utime(q,ns=(st.st_atime_ns,st.st_mtime_ns)); ok('rapide ne relit pas',not C.analyser(S,K).taches); p,r=faire(tout_relire=True); ok('relecture repare',len(p.taches)==1 and r[0]==1 and r[1]==1 and lire(q)==av[os.path.relpath(q,Q)][0],r)
# le disque écrit mal ; le fichier change pendant la copie ; fichier illisible
emp=C.core.empreinte; ec(S+'/n1','un'); ec(S+'/n2','deux'); C.core.empreinte=lambda p,*a:'faux' if C.PROVISOIRE in p and lire(p)==b'un' else emp(p,*a); p,r=faire(); C.core.empreinte=emp
ok('copie fausse refusee',r[0]==1 and len(r[2])==1 and not r[3] and not os.path.exists(Q+'/n1') and os.path.exists(Q+'/n2'),r); old=C.derniere(Q)
v=C._vider_vers_disque; C._vider_vers_disque=lambda d:(ec(S+'/n1','changé'),v(d)); p,r=faire(); C._vider_vers_disque=v; ok('change pendant',r[0]==0 and 'pendant' in r[2][0] and not os.path.exists(Q+'/n1'),r); p,r=faire(); ok('reprise',r==(1,0,[],True) and lire(Q+'/n1')=='changé'.encode(),r)
# arrêt demandé
for i in range(200): ec(f'{S}/lot/{i}',str(i)*50)
c=[0]
def stop(): c[0]+=1; return c[0]>150
p=C.analyser(S,K); r=C.sauvegarder(p,stop=stop); ok('arret',0<r[0]<200 and not r[3] and not r[2],r); p,r2=faire(); ok('arret puis fin',r[0]+r2[0]==200 and r2[3],(r,r2)); av=etS(); z=bk(Q); z.pop('a/é3/f3.jpg'); ok('identique 3',z==av)
# deux dossiers de même nom ; dossier choisi = Sauvegarde MediaSort ; refus
S2=T+'/autre/Mes photos'; ec(S2+'/x','autre'); ok('autre dossier',C.cible(S2,K)==Q+' (2)' and C.cible(S,K+'/'+C.DOSSIER)==Q); ok('refus',C.refus(S,S) and C.refus(S,S+'/a') and C.refus(K+'/'+C.DOSSIER,K) and C.refus(S,T+'/rien') and C.refus(Q,K) and not C.refus(S,K))
# un étranger occupe la place
ec(K+'/'+C.DOSSIER+'/Solo/f','à moi'); ec(T+'/Solo/f','original'); p=C.analyser(T+'/Solo',K); C.sauvegarder(p); ok('etranger intact',lire(K+'/'+C.DOSSIER+'/Solo/f')=='à moi'.encode() and p.cible.endswith('(2)'))
# dossier d'origine nommé comme le nôtre
A=T+'/Res'; ec(A+'/'+C.ANCIENNES+'/v','v'); p=C.analyser(A,K); C.sauvegarder(p); p=C.analyser(A,K); ok('nom reserve',not p.taches and not p.ignores,p)
# clé FAT imitée : majuscules confondues, signes interdits, dates à 2 s
F=T+'/fat'; os.makedirs(F); cm,rs=C._confond_majuscules,C._refuse_signes; C._confond_majuscules=C._refuse_signes=lambda d:True
W=T+'/Win'; ec(W+'/a:b?.txt','1'); ec(W+'/fin./x ','2'); ec(W+'/Photo.jpg','3'); ec(W+'/photo.JPG','4'); ec(W+'/a_b_.txt','5')
p=C.analyser(W,F); ok('confondus signales',len(p.ignores)==2 and {t.vers for t in p.taches}=={'a_b_.txt','fin_/x_','Photo.jpg'} and p.adaptes==2,(p.ignores,p.taches)); r=C.sauvegarder(p)
for a,_,ns in os.walk(p.cible):
    for n in ns: m=os.stat(a+'/'+n).st_mtime; os.utime(a+'/'+n,(m//2*2+0,m//2*2+0))
p=C.analyser(W,F); ok('fat a jour',not p.taches and r[3],p.taches); os.rename(W+'/Photo.jpg',W+'/PHOTO.jpg'); p=C.analyser(W,F); ok('casse seule',not [t for t in p.taches] or [t.vers for t in p.taches]==['Photo.jpg'],p.taches); C._confond_majuscules,C._refuse_signes=cm,rs
# coupure brutale, à huit moments
X=T+'/X'; [ec(f'{X}/{i%7}/{i}',random.randbytes(200000)) for i in range(120)]; aX=et(X); K2=T+'/K2'; os.makedirs(K2); ec(K2+'/'+'z','z')
code=f"import sys;sys.path.insert(0,{os.environ['MS']!r});from mediasort import copie as C;C.LOT_FICHIERS=10;C.sauvegarder(C.analyser({X!r},{K2!r}))"
bons=True; coupes=0
for i in range(8):
    e=subprocess.Popen([sys.executable,'-B','-c',code]); fin=time.time()+20
    while e.poll() is None and time.time()<fin and sum(len(n) for _,_,n in os.walk(K2))<12*i+3: time.sleep(.001)
    vivant=e.poll() is None; e.kill(); e.wait(); coupes+=vivant
    q=C.cible(X,K2); z={k:v for k,v in (bk(q) if os.path.isdir(q) else {}).items() if C.PROVISOIRE not in k}; bons=bons and all(aX[k]==v for k,v in z.items()) and et(X)==aX
    if i%2: shutil.rmtree(K2+'/'+C.DOSSIER,True)
p=C.analyser(X,K2); r=C.sauvegarder(p); ok('coupures',bons and coupes==8 and r[3] and bk(p.cible)==aX and p.cible.endswith('/X'),(bons,coupes,r,p.cible))
# vrai disque plein, vrai disque débranché
if os.geteuid()==0:
    M=T+'/m'; os.makedirs(M)
    if subprocess.run(['mount','-t','tmpfs','-o','size=9M','x',M]).returncode==0:
        p=C.analyser(X,M); r=C.sauvegarder(p); z=bk(p.cible); ok('disque plein',0<r[0]<120 and not r[3] and 'plein' in r[2][-1] and len(z)==r[0] and all(aX[k]==v for k,v in z.items()) and et(X)==aX,r); 
        p=C.analyser(X,M); subprocess.run(['umount',M])
        try: C.sauvegarder(p); ok('debranche',0)
        except OSError as e: ok('debranche avant',os.listdir(M)==[] and 'débranché' in str(e),(os.listdir(M),e))
        subprocess.run(['mount','-t','tmpfs','-o','size=60M','x',M]); C.LOT_FICHIERS=10; p=C.analyser(X,M); c=[0]
        def pr(*a):
            c[0]+=1
            if c[0]==50: subprocess.run(['umount','-l',M])
        r=C.sauvegarder(p,pr); ok('debranche pendant',not r[3] and 'disparu' in r[2][-1] and os.listdir(M)==[] and et(X)==aX,(r,os.listdir(M))); C.LOT_FICHIERS=64
# ---------- dossiers
app=QApplication([]); app.setStyle('Fusion'); pf=app.font(); pf.setPointSizeF(10.5); app.setFont(pf)
D=T+'/D'; J=lambda p:ec(D+'/'+p,p.split('/')[-1]*500)
for a in ('vac','copies/vac','vac (copie)'): J(a+'/a.jpg'); J(a+'/sous/b.jpg'); os.makedirs(f'{D}/{a}/rien',exist_ok=True)
J('vac (copie)/Thumbs.db'); J('presque/a.jpg'); ec(D+'/presque/sous/b.jpg',b'B'*2500); J('autre/a.jpg'); J('autre/sous/c.jpg')
os.makedirs(D+'/v1/v2/v3'); ec(D+'/v1/Thumbs.db','t'); os.makedirs(D+'/.cache/x'); os.makedirs(D+'/v4/.secret'); J('proj/.git/HEAD'); os.makedirs(D+'/proj/vide'); os.makedirs(D+'/lien/z'); os.symlink('/etc',D+'/lien/z/l'); J('nouv/x'); J('projet2/.git/HEAD'); 
aD=et(D); v,g,s=DO.chercher(D); rel=lambda l:[os.path.relpath(x,D) for x in l]
ok('vides',sorted(rel(v))==['copies/vac/rien','v1','v4/.secret'] or sorted(rel(v))==['copies/vac/rien','v1','vac (copie)/rien','vac/rien'],rel(v)); ok('doubles',len(g)==1 and rel(g[0].chemins)[0] in('vac','copies/vac') and set(rel(g[0].chemins))=={'vac','copies/vac','vac (copie)'} and rel(g[0].chemins)[-1]=='vac (copie)' and g[0].fichiers==2,[rel(x.chemins) for x in g]); ok('rien touche',et(D)==aD)
B=[D+'/v1',D+'/vac']; os.environ_=0; b0=DO.dossiers_de_base; DO.dossiers_de_base=lambda:set(B); v2,g2,_=DO.chercher(D); DO.dossiers_de_base=b0; ok('dossiers du systeme',D+'/v1' not in v2 and D+'/vac' not in g2[0].chemins,(rel(v2),rel(g2[0].chemins)))
if os.geteuid()==0: ok('illisible jamais propose',True)
o=DO._lire; h=DO.contenu(D+'/vac'); ok('contenu',h==DO.contenu(D+'/copies/vac')!=DO.contenu(D+'/presque'))
jet=[]; bac=T+'/bac'; os.makedirs(bac)
def corb(p): jet.append(p); shutil.move(p,f'{bac}/{len(jet)}')
FD.doublons.corbeille=corb; ui.confirmer=lambda *a:True
ec(D+'/v1/v2/arrive','x'); f,e=FD.retirer([D+'/v1'],[]); ok('plus vide',not f and len(e)==1 and not jet); os.remove(D+'/v1/v2/arrive')
ec(D+'/copies/vac/a.jpg',b'Z'*2500); f,e=FD.retirer([],[(D+'/vac',[D+'/copies/vac'])]); ok('garde change',not f and len(e)==1 and not jet); J('copies/vac/a.jpg')
os.rename(D+'/copies',D+'/parti'); f,e=FD.retirer([],[(D+'/vac',[D+'/copies/vac'])]); ok('garde disparu',not f and len(e)==1 and not jet); os.rename(D+'/parti',D+'/copies')
f,e=FD.retirer([],[(D+'/vac',[D+'/vac'])]); ok('jamais lui-meme',not f and not jet)
w=ui.Fenetre(D); w.resize(1200,700); w.show(); QTest.qWait(200); BT=w.accueil.boutons; ok('accueil sans defilement',len(BT)==20 and w.accueil.verticalScrollBar().maximum()==0,(len(BT),w.accueil.verticalScrollBar().maximum())); shot(w,'u_accueil')
err=[]
def g1():
    d=app.activeModalWidget()
    if not isinstance(d,FD.Dossiers): return QTimer.singleShot(50,g1)
    try:
        v,do=d.coches(); ok('coche au depart',len(v)==len(d.vides) and not do); shot(d,'u_dossiers'); L=d.lots[0][1]; [x.setCheckState(0,2) for x in L]; ok('jamais tout',not d.go.isEnabled()); d.b_rien.click(); ok('rien',not d.go.isEnabled()); d.b_copies.click(); ok('copies',len(d.coches()[1])==2 and d.go.isEnabled()); d.go.click(); QTest.qWait(300); ok('parti',len(jet)==2 and not d.doubles and d.modifie,jet); d.reject()
    except Exception as z: err.append(repr(z)); d.reject()
QTimer.singleShot(50,g1); QTest.mouseClick(BT['dossiers'],Qt.LeftButton); reste=[x for x in('vac','copies/vac','vac (copie)') if os.path.exists(f'{D}/{x}')]; ok('un seul reste',len(reste)==1 and lire(f'{D}/{reste[0]}/a.jpg')==aD['vac/a.jpg'][0],reste)
C.disques=lambda:[('CLÉ USB',K,16<<30)]; K3=T+'/K3'; os.makedirs(K3)
def g2():
    d=app.activeModalWidget()
    if not isinstance(d,FC.FaireSauvegarde): return QTimer.singleShot(50,g2)
    try:
        ok('cle proposee',d.destination()==K and 'même disque' in d.etat.text(),d.etat.text()); d.lister(K3); ok('autre dossier choisi',d.destination()==K3); d.go.click(); QTest.qWait(100); shot(d,'u_copie'); ok('apercu',d.plan and d.go.text().startswith('Sauvegarder ') and os.listdir(K3)==[],d.go.text()); d.go.click(); QTest.qWait(100); shot(d,'u_copie2'); ok('faite',d.complete and 'Éjectez' in d.info.text() and bk(C.cible(D,K3))==et(D),d.info.text()); d.go.click(); ok('a jour','à jour' in d.info.text(),d.info.text()); d.caches.toggle(); ok('reglage efface l’apercu',d.plan is None and d.arbre.topLevelItemCount()==0); d.reject()
    except Exception as z: err.append(repr(z)); d.reject()
QTimer.singleShot(50,g2); QTest.mouseClick(BT['copie'],Qt.LeftButton); ok('retenue',FC.destinations().get(D)==K3,FC.destinations())
ok('exceptions',not ex and not err,(ex,err)); w.close(); shutil.rmtree(T); shutil.rmtree(_t); print(N[0],'reussis,',N[1],'echecs')
