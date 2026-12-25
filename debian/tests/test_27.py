import os, sys, tempfile
_t=tempfile.mkdtemp(prefix='h',dir=os.path.expanduser('~/w')); OUT0=os.path.expanduser('~/w')
if 'MS' not in os.environ: os.environ['MS']=OUT0+'/src'
exec(open(__file__.replace('test_27','test_ui')).read().split("app=QApplication")[0])
from mediasort import rassembler as A, frassembler as FA
def shot(o,n): QTest.qWait(150); o.grab().save(f'{OUT}/{n}.png')
# un dossier personnel en désordre ; HOME ne change qu'après le calcul des chemins de test
H=T+'/moi'; os.environ['HOME']=H; B=H+'/Bureau'; os.makedirs(H+'/.config'); open(H+'/.config/user-dirs.dirs','w').write(''.join(f'XDG_{k}_DIR="$HOME/{v}"\n' for k,v in dict(DESKTOP='Bureau',DOCUMENTS='Documents',PICTURES='Images',DOWNLOAD='Téléchargements',MUSIC='Musique',VIDEOS='Vidéos').items())); os.environ['XDG_CONFIG_HOME']=H+'/.config'
def f(p,n=20000,t=None): p=H+'/'+p; os.makedirs(os.path.dirname(p),exist_ok=True); open(p,'wb').write((t or p).encode()*(n//len((t or p).encode())+1)); return p
for p in ('Images/a.jpg','Images/été/a.jpg','Images/été/a.CR2','Images/été/a.xmp','Images/été/a.CR2.xmp','Bureau/film.MP4','Bureau/film.srt','Documents/lettre.odt','Documents/ouvert.odt','Téléchargements/facture.pdf','Téléchargements/setup.exe','Musique/x/01.mp3','Musique/x/01.lrc','vrac/deep/er/b.png','photo.jpeg','note.txt'): f(p)
f('Images/icone.png',500)
f('.cache/c.jpg'); f('Documents/.cachee.pdf'); f('projet/.git/HEAD'); f('projet/doc/img.png'); f('Nextcloud/.nextcloudsync.log'); f('Nextcloud/n.jpg'); f('snap/s.jpg'); f('jeu/jeu.exe'); f('jeu/data/fond.jpg'); f('Documents/page.html'); f('Documents/page_fichiers/p.jpg'); f('Documents/.~lock.ouvert.odt#',30); f('livres/metadata_db_prefs_backup.json'); f('livres/l.epub'); f('archives.zip')
os.symlink(H+'/Images/a.jpg',H+'/lien.jpg'); os.symlink('/usr',H+'/sys'); os.symlink(H+'/Images',H+'/img2')
def et(): return {os.path.relpath(os.path.join(a,n),H):(open(os.path.join(a,n),'rb').read()[:80],os.stat(os.path.join(a,n)).st_mtime_ns) for a,_,ns in os.walk(H) for n in ns}|{os.path.relpath(a,H)+'/':0 for a,_,_ in os.walk(H)}
app=QApplication([]); app.setStyle('Fusion'); pf=app.font(); pf.setPointSizeF(10.5); app.setFont(pf)
av=et(); D=B+'/'+A.NOM; ok('bureau',A.bureau()==B,A.bureau())
r=A.chercher([H],D); n=sorted(os.path.relpath(x.chemin,H) for x in r.fichiers); ok('trouves',n==sorted(['Images/a.jpg','Images/icone.png','Images/été/a.jpg','Images/été/a.CR2','Bureau/film.MP4','Documents/lettre.odt','Téléchargements/facture.pdf','Musique/x/01.mp3','vrac/deep/er/b.png','photo.jpeg','note.txt','jeu/data/fond.jpg']),n)
e={os.path.relpath(p,H):x for p,x in r.ecartes}; ok('ecartes',e=={'projet':A.PROJET,'Nextcloud':A.SYNCHRO,'livres':A.LOGICIEL,'Documents/page_fichiers':A.WEB,'Documents/ouvert.odt':A.OUVERT},e); ok('doute',{os.path.relpath(x,H) for x in r.doutes}=={'jeu','jeu/data'},r.doutes)
ok('racine explicite',[os.path.basename(x.chemin) for x in A.chercher([H+'/Nextcloud'],D).fichiers]==['n.jpg'] and sum('Nextcloud' in x.chemin for x in A.chercher([H,H+'/Nextcloud'],D).fichiers)==1 and len(A.chercher([H,H+'/Images'],D).fichiers)==len(r.fichiers)); ok('refus',A.refus('/') and A.refus('/usr/share') and A.refus('/home') and not A.refus(H) and A.refus(H+'/rien') and A.refus(H+'/sys'))
fs=[x for x in r.fichiers if not A.est_petite(x) and os.path.dirname(x.chemin) not in r.doutes]; pl=A.planifier(fs,D); R2={os.path.relpath(a,H):os.path.relpath(b,D) for a,b in pl}; print(R2)
ok('plan',R2['Images/a.jpg']=='Images/a.jpg' and R2['Images/été/a.jpg']=='Images/a (2).jpg' and R2['Images/été/a.CR2']=='Images/a (2).CR2' and R2['Images/été/a.xmp']=='Images/a (2).xmp' and R2['Images/été/a.CR2.xmp']=='Images/a (2).CR2.xmp' and R2['Bureau/film.srt']=='Vidéos/film.srt' and R2['Musique/x/01.lrc']=='Musique/01.lrc' and len(R2)==14,len(R2))
R3={os.path.relpath(a,H):os.path.relpath(b,D) for a,b in A.planifier(fs,D,True)}; ok('avec dossiers',R3['Images/été/a.jpg']=='Images/été/a.jpg' and R3['vrac/deep/er/b.png']=='Images/vrac/deep/er/b.png' and R3['Musique/x/01.mp3']=='Musique/x/01.mp3' and R3['photo.jpeg']=='Images/photo.jpeg',R3)
k,er=A.appliquer(pl,[H],True); ok('deplaces',k==14 and not er,(k,er)); ok('vides retires',not os.path.exists(H+'/vrac') and os.path.isdir(H+'/Images') and os.path.isdir(H+'/Musique') and not os.path.exists(H+'/Images/été') and os.path.isdir(H+'/projet')); ok('contenu',all(open(b,'rb').read(80)==av[os.path.relpath(a,H)][0] and os.stat(b).st_mtime_ns==av[os.path.relpath(a,H)][1] for a,b in pl))
f('Images/a.jpg',t='nouvelle'); pl=A.planifier([x for x in A.chercher([H],D).fichiers if x.chemin.endswith('Images/a.jpg')],D); ok('deuxieme fois',[os.path.basename(b) for _,b in pl]==['a (3).jpg'],pl); os.remove(H+'/Images/a.jpg')
print(core.annuler(core.dernier_journal())); ok('annule',et()==av,set(et())^set(av))
# arret au milieu, nom pris au dernier moment, dossier protege
A.LOT=4; c=[0]
def stop(): c[0]+=1; return c[0]>7
pl=A.planifier(fs,D); k,er=A.appliquer(pl,[H],stop=stop); ok('arret',0<k<14 and not er,(k,er)); x=core.annuler(core.dernier_journal()); ok('annule apres arret',x[1]==[] and et()==av,x)
pl=A.planifier(fs,D); os.makedirs(D+'/Images'); f('Bureau/'+A.NOM+'/Images/photo.jpeg',t='autre'); k,er=A.appliquer(pl,[H]); ok('jamais ecrase',k==13 and len(er)==1 and open(D+'/Images/photo.jpeg','rb').read(5)==b'autre',(k,er)); print(core.annuler(core.dernier_journal())); os.remove(D+'/Images/photo.jpeg'); os.rmdir(D+'/Images'); os.rmdir(D); ok('annule 3',et()==av); A.LOT=100
G=H+'/gros'; os.makedirs(G)
for i in range(4000): open(f'{G}/{i}.txt','w').write('x')
t=time.time(); r=A.chercher([H],D); pl=A.planifier(r.fichiers,D); t1=time.time()-t; t=time.time(); k,_=A.appliquer(pl,[H]); t2=time.time()-t; core.annuler(core.dernier_journal()); print('4000 fichiers',round(t1,2),round(t2,2)); ok('rapide',k>4000 and t1<5 and t2<8); shutil.rmtree(G); ok('annule 4',et()==av)
# fenetre
ui.confirmer=lambda *a:True; msgs=[]; ui.Fenetre.bilan=lambda s,t,e:msgs.append((t,e)); w=ui.Fenetre(H+'/Images'); w.resize(1200,730); w.show(); QTest.qWait(200)
BT=w.accueil.boutons; ok('nombre de boutons',len(BT)==20 and list(BT)[2:4]==['doublons','rassembler'] and w.accueil.verticalScrollBar().maximum()==0,list(BT)); shot(w,'t_accueil')
def g():
    d=app.activeModalWidget()
    if not isinstance(d,FA.Rassembler): return QTimer.singleShot(50,g)
    try:
        L={x.text(0):x for x in d.lignes()}; ok('fenetre',d.go.text()=='Rassembler 10 fichier(s)' and L['jeu/data'].checkState(0)==0 and d.types['Images'].text()=='Images (6)',(d.go.text(),d.types['Images'].text(),list(L))); d.arbre.expandItem(L['Images/été']); d.arbre.expandItem(d.arbre.topLevelItem(d.arbre.topLevelItemCount()-1)); ok('deplie',L['Images/été'].childCount()==2); shot(d,'t_rassembler'); ok('taille',d.height()<=720 and d.width()<=1100,(d.width(),d.height()))
        L['Images'].setCheckState(0,0); d.types['Musique'].click(); d.petites.click(); d.petites.click(); d.types['Musique'].click(); L={x.text(0):x for x in d.lignes()}; ok('choix garde',L['Images'].checkState(0)==0 and L['Musique/x'].checkState(0)==2 and '9 fichier' in d.go.text(),d.go.text()); d.go.click()
    except Exception as z: ex.append(repr(z)); d.reject()
QTimer.singleShot(50,g); QTest.mouseClick(BT['rassembler'],Qt.LeftButton); ok('fini',msgs and '13 fichier' in msgs[-1][0] and 'dont 4' in msgs[-1][0] and not msgs[-1][1],msgs); ok('dossier a traiter',w.racine==D and os.path.exists(H+'/Images/a.jpg') and os.path.exists(D+'/Images/a.CR2') and os.path.exists(H+'/jeu/data/fond.jpg'),w.racine)
w.choisir(H+'/Images'); w.annuler(); ok('annule fenetre',{k:v for k,v in et().items() if not k.startswith('.config')}=={k:v for k,v in av.items() if not k.startswith('.config')},set(et())^set(av))
ok('exceptions',not ex,ex); w.close(); shutil.rmtree(T); shutil.rmtree(_t); print(N[0],'reussis,',N[1],'echecs')
