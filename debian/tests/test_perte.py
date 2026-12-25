"""Tests sévères de « Tout rassembler » : aucun fichier ne doit être perdu, quoi qu'il arrive. A lancer en root (montages)."""
import hashlib, os, random, shutil, signal, stat, subprocess, sys, tempfile, time
from collections import Counter
MS=os.environ.get('MS',os.path.expanduser('~/w/src')); sys.path.insert(0,MS)
if len(sys.argv)<2:
    P=[(n,subprocess.Popen([sys.executable,'-B',__file__,n],stdout=subprocess.PIPE,stderr=subprocess.STDOUT)) for n in ('hasard','coupures','coupures_disque','plein','droits','changements','relances','formats')]
    r=[(n,p.communicate()[0].decode('utf8','replace'),p.returncode) for n,p in P]
    for n,t,c in r: print(f'--- {n} ({c})\n{t.rstrip()}')
    T='\n'.join(t for _,t,_ in r); print(T.count('ok '),'reussis,',T.count('ECHEC')+sum(c!=0 for _,_,c in r),'echecs'); sys.exit()
W=tempfile.mkdtemp(prefix='perte',dir=os.path.expanduser('~/w')); H=W+'/moi'; os.makedirs(H); os.environ.update(HOME=H,XDG_DATA_HOME=W+'/data',XDG_CONFIG_HOME=W+'/cfg')
from mediasort import core, rassembler as A
A.LOT=20
def ok(n,c,i=''): print('ok ' if c else 'ECHEC',n,'' if c else ascii(i)[:600])
sha=lambda p:hashlib.sha256(open(p,'rb').read()).hexdigest()
def etat(*racines):
    r={}
    for x in racines:
        for a,ds,ns in os.walk(x):
            for d in ds: r[os.path.join(a,d)]=oct(os.stat(os.path.join(a,d)).st_mode)
            for n in ns: p=os.path.join(a,n); st=os.lstat(p); r[p]=('lien',os.readlink(p)) if stat.S_ISLNK(st.st_mode) else (sha(p),st.st_mtime_ns,oct(st.st_mode),st.st_size)
    return r
contenus=lambda e:Counter(v[:3] for v in e.values() if isinstance(v,tuple) and v[0]!='lien')
STEMS=['a','A','photo','Photo','été','e\u0301te\u0301','x'*250,'é'*124,'n (2)','-rf','.. x','deux\nlignes','esp  ace ','\udce9t\udce9','日本','a.b','CON','%s$HOME`id`','"\'']
EXTS=['.jpg','.JPG','.CR2','.mp4','.pdf','.txt','.mp3','.xmp','.lrc','.srt','.zip','.jpg.xmp','']
def desordre(rng,base,n,taille=60000):
    ds=[base]
    for _ in range(n//8):
        d=os.path.join(rng.choice(ds),rng.choice(['v','été','\udce9','a b','deux\nl','x'*80])+str(rng.randrange(6)))
        if len(os.fsencode(d))<3000 and not os.path.isdir(d): os.mkdir(d); os.chmod(d,rng.choice([0o755,0o700,0o775])); ds.append(d)
    for i in range(n):
        s,e=rng.choice(STEMS),rng.choice(EXTS)
        while len(os.fsencode(s+e))>255: s=s[:-1]
        p=os.path.join(rng.choice(ds),s+e)
        if not os.path.lexists(p):
            open(p,'wb').write(rng.randbytes(rng.choice([0,10,taille//3,taille]))); os.chmod(p,rng.choice([0o644,0o600,0o444])); t=rng.randrange(10**9,17*10**8)*10**9+rng.randrange(10**9); os.utime(p,ns=(t,t))
def monter(d,o='size=60m'): os.makedirs(d,exist_ok=True); subprocess.run(['mount','-t','tmpfs','-o',o,'tmpfs',d],check=True)
def rassembler(src,dest,garder=False,vider=False,stop=None): return A.appliquer(A.planifier(A.chercher(src,dest).fichiers,dest,garder),src,vider,stop=stop)
def comme_avant(av,*r): e=etat(*r); return e==av or [(k,av.get(k),e.get(k)) for k in {*e,*av} if e.get(k)!=av.get(k)][:4]
def hasard():
    n=0
    for g in range(30):
        rng=random.Random(g); D=H+'/Bureau/'+A.NOM; os.makedirs(H+'/Bureau',exist_ok=True); desordre(rng,H,150); av=etat(H); k,e=rassembler([H],D,g%2,g%3==0); ap=etat(H); n+=k
        if e or contenus(ap)!=contenus(av): return ok(f'graine {g}',0,(e,contenus(av)-contenus(ap)))
        x=core.annuler(core.dernier_journal()); c=comme_avant(av,H)
        if x[1] or c is not True: return ok(f'annulation {g}',0,(x,c))
        shutil.rmtree(H); os.makedirs(H)
    ok(f'30 dossiers au hasard, {n} deplacements, contenu, dates, droits et retour exacts',n>1500)
def tuer(src,dest,tours,racines,minutes):
    morts=milieu=0
    for g in range(tours):
        rng=random.Random(100+g); desordre(rng,src,120); av=etat(*racines)
        code=f"import sys,os,time;sys.path.insert(0,{MS!r});from mediasort import core,rassembler as A;A.LOT=20;print('x',flush=True);A.appliquer(A.planifier(A.chercher([{src!r}],{dest!r}).fichiers,{dest!r}),[{src!r}],{bool(g%2)})"
        p=subprocess.Popen([sys.executable,'-B','-c',code],stdout=subprocess.PIPE); p.stdout.readline(); time.sleep(rng.random()*minutes); p.send_signal(signal.SIGKILL); morts+=p.wait()==-9; ap=etat(*racines)
        perdu=contenus(av)-contenus(ap); j=core.dernier_journal(); milieu+=bool(j) and ap!=av
        if perdu: return ok(f'coupure {g}',0,perdu)
        if j:
            x=core.annuler(j); c=comme_avant(av,*racines)
            if x[1] or c is not True: return ok(f'retour apres coupure {g}',0,(x,c))
        for d in racines:
            for n in os.listdir(d): p=os.path.join(d,n); shutil.rmtree(p) if os.path.isdir(p) else os.remove(p)
    ok(f'{tours} coupures brutales, dont {milieu} en plein deplacement : rien de perdu, retour exact',milieu>=tours//4,(morts,milieu))
def coupures(): os.makedirs(H+'/s'); tuer(H+'/s',H+'/s/Bureau/'+A.NOM,40,[H+'/s'],.12)
def coupures_disque():
    M=W+'/usb'; monter(M); os.makedirs(H+'/b')
    try: tuer(M,H+'/b/'+A.NOM,40,[M,H+'/b'],.5)
    finally: subprocess.run(['umount','-l',M])
def plein():
    M=W+'/petit'; monter(M,'size=1m'); S=H+'/s'; os.makedirs(S)
    try:
        desordre(random.Random(1),S,150); av=etat(S); fs=A.chercher([S],M+'/'+A.NOM).fichiers; ok('place insuffisante annoncee',A.manque_de_place(fs,M+'/'+A.NOM)>0 and A.manque_de_place(fs,H+'/t')==0)
        k,e=rassembler([S],M+'/'+A.NOM); ap=etat(S,M); ok('disque plein : erreurs dites, rien de perdu, aucune copie tronquee',e and k and contenus(ap)==contenus(av),(k,len(e),contenus(av)-contenus(ap),contenus(ap)-contenus(av))); x=core.annuler(core.dernier_journal()); ok('disque plein : retour exact',not x[1] and comme_avant(av,S) is True and not os.listdir(M),(x,comme_avant(av,S),os.listdir(M)))
        # historique impossible à commencer : l'action précédente reste annulable
        k,e=rassembler([S],H+'/Z/'+A.NOM); prec=core.dernier_journal(); vrai=os.fsync; open(H+'/s/neuf.txt','w').write('n')
        def panne(fd): raise OSError(28,'plein')
        os.fsync=panne
        try: rassembler([S],H+'/Y/'+A.NOM); z=0
        except OSError: z=1
        os.fsync=vrai; ok('historique non commence : la vraie derniere action reste',z and core.dernier_journal()==prec and os.path.exists(H+'/s/neuf.txt'),z); os.remove(H+'/s/neuf.txt'); x=core.annuler(prec); ok('et s annule',comme_avant(av,S) is True,x); shutil.rmtree(H+'/Z',True); shutil.rmtree(H+'/Y',True)
        # ligne coupee en deux par un disque plein, puis place retrouvee
        j=core.Journal('t'); j.noter(op='mkdir',dossier='a'); f0=j.f
        class Petit:
            n=0
            def write(s,b):
                s.n+=1
                if s.n>1: raise OSError(28,'plein')
                return f0.write(b[:7])
            def __getattr__(s,k): return getattr(f0,k)
        j.f=Petit()
        try: j.noter(op='mkdir',dossier='perdu')
        except OSError: pass
        j.f=f0; j.noter(op='mkdir',dossier='b'); j.__exit__(); ok('ligne coupee effacee',[o.get('dossier') for o in core.lire_journal(j.chemin)]==[None,'a','b'] and len(open(j.chemin).readlines())==3); os.remove(j.chemin)
        # historique sur un disque plein
        J=W+'/hist'; monter(J,'size=16k'); core.DOSSIER_JOURNAUX=J+'/j'; k,e=rassembler([S],H+'/Bureau/'+A.NOM); ap=etat(H); ok('historique plein : arret, rien de perdu',e and contenus(ap)==contenus(av) and 'historique' in ' '.join(e),(k,e[-1:])); j=core.dernier_journal(); x=core.annuler(j); ok('historique plein : retour exact',comme_avant(av,S) is True,(k,x,comme_avant(av,S))); subprocess.run(['umount','-l',J])
    finally: subprocess.run(['umount','-l',M])
def droits():
    S=H+'/s'; f=lambda p,t='x':(os.makedirs(os.path.dirname(S+'/'+p),exist_ok=True),open(S+'/'+p,'w').write(p+t)); f('libre.jpg'); f('lecture.jpg'); os.chmod(S+'/lecture.jpg',0o444); f('ferme/a.jpg'); f('ferme/b.pdf'); f('secret/c.jpg'); f('illisible.jpg')
    os.symlink('/etc/passwd',S+'/pw.txt'); os.symlink(S+'/ferme',S+'/boucle'); os.symlink(S,S+'/ferme/retour'); os.mkfifo(S+'/tube.txt')
    subprocess.run(['chown','-R','65534:65534',H]); os.chmod(S+'/ferme',0o555); os.chmod(S+'/secret',0); os.chmod(S+'/illisible.jpg',0); os.makedirs(W+'/data'); os.chown(W+'/data',65534,65534); os.chmod(W,0o755); mode=os.stat('/root').st_mode
    im=subprocess.run(['chattr','+i',S+'/libre.jpg'],capture_output=True).returncode==0
    os.chmod('/root',mode|0o001)
    pid=os.fork()
    if not pid:
        try:
            os.setgid(65534); os.setuid(65534); r=A.chercher([S],H+'/B/'+A.NOM); n=sorted(os.path.basename(x.chemin) for x in r.fichiers); ok('liens, tube et dossier interdit laisses',n==['a.jpg','b.pdf','illisible.jpg','lecture.jpg','libre.jpg'] and any(t==A.ILLISIBLE for _,t in r.ecartes),(n,r.ecartes))
            k,e=A.appliquer(A.planifier(r.fichiers,H+'/B/'+A.NOM),[S]); ok('proteges restes en place, erreurs dites',k==(2 if im else 3) and len(e)==(3 if im else 2) and os.path.exists(S+'/ferme/a.jpg'),(k,e,im)); x=core.annuler(core.dernier_journal()); ok('retour',not x[1] and os.path.exists(S+'/lecture.jpg') and not os.path.exists(H+'/B/'+A.NOM),x)
        except Exception as z: ok('droits',0,repr(z))
        sys.stdout.flush(); os._exit(0)
    os.waitpid(pid,0); os.chmod('/root',mode); subprocess.run(['chattr','-i',S+'/libre.jpg'],capture_output=True)
    # d'un autre disque, depuis un dossier protege en ecriture : pas de double
    M=W+'/ro'; monter(M); open(M+'/a.jpg','w').write('ro'); subprocess.run(['mount','-o','remount,ro',M]); k,e=rassembler([M],H+'/C/'+A.NOM); ok('disque en lecture seule : ni perte ni double',k==0 and len(e)==1 and os.path.exists(M+'/a.jpg') and not any(n for _,_,n in os.walk(H+'/C')),(k,e)); subprocess.run(['umount','-l',M])
def changements():
    S=H+'/s'; D=H+'/B/'+A.NOM; f=lambda p,t='x':(os.makedirs(os.path.dirname(S+'/'+p),exist_ok=True),open(S+'/'+p,'w').write(p+t)); [f(x) for x in ('part.pdf','part.pdf.part','a.jpg','b.jpg','c.jpg','d.jpg','e.jpg')]
    p=subprocess.Popen([sys.executable,'-c',f"f=open({S+'/ecrit.mp4'!r},'w');f.write('z');f.flush();print(1,flush=True);import time;time.sleep(60)"],stdout=subprocess.PIPE); p.stdout.readline(); r=A.chercher([S],D); p.kill(); e={os.path.basename(a):b for a,b in r.ecartes}; ok('fichiers en cours laisses',e=={'part.pdf':A.EN_COURS,'ecrit.mp4':A.EN_COURS},e)
    pl=A.planifier(r.fichiers,D); os.remove(S+'/a.jpg'); f('b.jpg','nouveau'); os.remove(S+'/c.jpg'); os.makedirs(S+'/c.jpg'); os.makedirs(D+'/Images'); open(D+'/Images/d.jpg','w').write('deja'); k,e=A.appliquer(pl,[S]); ok('change apres l apercu',open(D+'/Images/b.jpg').read()=='b.jpgnouveau' and open(D+'/Images/d.jpg').read()=='deja' and open(S+'/d.jpg').read()=='d.jpgx',(k,e)); open(D+'/Images/b.jpg','a').write('+retouche'); f('e.jpg','homonyme'); x=core.annuler(core.dernier_journal()); ok('annuler garde les retouches et n ecrase pas',open(S+'/b.jpg').read()=='b.jpgnouveau+retouche' and open(S+'/e.jpg').read()=='e.jpghomonyme' and open(D+'/Images/e.jpg').read()=='e.jpgx' and len(x[1])==1,x)
    # deplacement refuse au dernier moment, original efface ensuite : l'annulation ne doit pas prendre le fichier d'un autre
    os.makedirs(H+'/r'); [open(f'{H}/r/{n}','w').write('mien') for n in ('m.jpg','n.jpg')]; vd=core.deplacer
    def pris(a,b): open(b,'w').write('autrui'); vd(a,b)
    core.deplacer=pris; k,e=rassembler([H+'/r'],H+'/R'); core.deplacer=vd; [os.remove(f'{H}/r/{n}') for n in ('m.jpg','n.jpg')]; x=core.annuler(core.dernier_journal()); ok('le fichier d un autre n est pas pris',k==0 and len(e)==2 and open(H+'/R/Images/m.jpg').read()=='autrui' and not os.listdir(H+'/r') and not x[1],(k,e,x))
    ok('accents en un ou deux signes',[os.path.basename(b) for _,b in A.planifier([A.Trouve('/q/1/\u00e9.jpg','Images',1,'/q'),A.Trouve('/q/2/e\u0301.jpg','Images',1,'/q')],'/z')]==['\u00e9.jpg','e\u0301 (2).jpg'])
    p=H+'/fat.jpg'; open(p,'w').write('q'); t=1700000001*10**9+5; os.utime(p,ns=(t,t)); j=core.Journal('t'); j.noter(de=p,vers=H+'/fat2.jpg',mtime=t); core.deplacer(p,H+'/fat2.jpg'); os.utime(H+'/fat2.jpg',ns=(t,1700000000*10**9)); j.__exit__(); core.annuler(j.chemin); ok('date arrondie par une carte FAT remise',os.stat(p).st_mtime_ns==t)
    M=W+'/usb'; monter(M); open(M+'/v.mp4','w').write('debut'); vrai=core.copier_sur
    def pendant(a,b): vrai(a,b); open(a,'a').write('suite')
    core.copier_sur=pendant; k,e=rassembler([M],D+'2'); core.copier_sur=vrai; ok('modifie pendant la copie : original garde seul',k==0 and open(M+'/v.mp4').read()=='debutsuite' and not any(n for _,_,n in os.walk(D+'2')),(k,e))
    def abime(a,b): shutil.copyfile(a,b); open(b,'r+').write('X')
    c2=shutil.copy2; shutil.copy2=abime; k,e=rassembler([M],D+'3'); shutil.copy2=c2; ok('copie abimee refusee',k==0 and open(M+'/v.mp4').read()=='debutsuite' and 'ne correspond pas' in e[0] and not any(n for _,_,n in os.walk(D+'3')),(k,e)); subprocess.run(['umount','-l',M])
    shutil.rmtree(H); os.makedirs(S+'/x'); f('x/a.jpg'); f('b.jpg'); os.link(S+'/b.jpg',S+'/x/b.jpg'); k,e=rassembler([S],D,vider=True); ok('liens durs',k==3 and len(os.listdir(D+'/Images'))==3,e); shutil.rmtree(S); x=core.annuler(core.dernier_journal()); ok('dossier d origine efface entre-temps : recree',not x[1] and os.path.exists(S+'/x/a.jpg') and os.path.exists(S+'/b.jpg'),x)
def relances():
    D=H+'/Bureau/'+A.NOM; os.makedirs(H+'/Bureau'); E=[]
    for g in range(8):
        desordre(random.Random(200+g),H+'/Bureau' if g%2 else H,60); E.append(etat(H)); k,e=rassembler([H],D,g%3==0,True)
        if e or contenus(etat(H))!=contenus(E[-1]): return ok(f'relance {g}',0,(e,contenus(E[-1])-contenus(etat(H))))
    ok('huit relances, tout est la',1); bloques=0
    for g in range(7,-1,-1):
        # les fichiers arrivés après cette étape sont encore là ; un homonyme arrivé entre-temps est signalé, pas écrasé
        t=contenus(etat(H)); x=core.annuler(core.dernier_journal()); e=etat(H); c=[k for k in E[g] if e.get(k)!=E[g][k]]; bloques+=len(x[1])
        if contenus(e)!=t or len(c)>len(x[1])*2: return ok(f'huit annulations ({g})',0,(x,c))
    ok(f'huit annulations en chaine, tout revient ({bloques} homonymes signales)',True)
def formats():
    # vraies partitions dans un fichier, si la machine le permet : cle USB (FAT) et ext4
    for t,o in (('vfat',['-F','32']),('exfat',[]),('ext4',['-q'])):
        img,M=f'{W}/{t}.img',f'{W}/{t}'; os.makedirs(M); open(img,'wb').truncate(64<<20)
        if not shutil.which('mkfs.'+t) or subprocess.run(['mkfs.'+t,*o,img],capture_output=True).returncode or subprocess.run(['mount','-o','loop',img,M],capture_output=True).returncode: print('NON ESSAYE',t); continue
        S=H+'/'+t; os.makedirs(S); [open(f'{S}/{n}','w').write(n) for n in ('é.jpg','É.jpg','a.jpg','A.JPG','x:y?.pdf','long'+'z'*240+'.txt','b.mp3')]; av=etat(S); k,e=rassembler([S],M+'/'+A.NOM); ap=etat(S,M); perdu=Counter(v[0] for v in av.values())-Counter(v[0] for v in ap.values() if isinstance(v,tuple)); ok(f'vers {t} ({k} deplaces, {len(e)} refuses)',not perdu and k>=4,(k,e,perdu)); x=core.annuler(core.dernier_journal()); c=etat(S); ok(f'retour de {t}',not x[1] and {p:v[0] for p,v in c.items()}=={p:v[0] for p,v in av.items()} and all(abs(c[p][1]-av[p][1])<=2*10**9 for p in av),(x,comme_avant(av,S))); subprocess.run(['umount','-l',M])
try: globals()[sys.argv[1]]()
finally:
    subprocess.run(f'chattr -R -i {W} 2>/dev/null; rm -rf {W}',shell=True)
