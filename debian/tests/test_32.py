# 3.2 : genres manquants, compléter un par un
import os, sys, tempfile
_t=tempfile.mkdtemp(prefix='h',dir=os.path.expanduser('~/w'))
if 'MS' not in os.environ: os.environ['MS']=os.path.expanduser('~/w/src')
exec(open(__file__.replace('test_32','test_ui')).read().split("app=QApplication")[0])
import subprocess, hashlib
from mediasort import musique as M, controle as C, fgenres as G, fmusique as F, fmusique_outils as O
def shot(o,n): QTest.qWait(150); o.grab().save(f'{OUT}/{n}.png')
app=QApplication([]); app.setStyle('Fusion'); pf=app.font(); pf.setPointSizeF(10.5); app.setFont(pf)
vide={c:'' for c in M.CHAMPS}
mk=lambda n,**t:M.Morceau(n,tags={**vide,**t},origine={**vide,**t})
g=lambda l:[(c.sujet,len(c.morceaux),[a for a,_ in c.choix],c.cochee) for c in C.controler(l) if c.groupe==C.GENRE]
A=[mk(f'/m/a/{i}.mp3',titre=f't{i}',artiste='X',album='Un',piste=str(i),genre=x) for i,x in enumerate(('Rock','','Unknown','Rock'),1)]
r=g(A); ok('album unanime coche',r==[('X : Un',2,['Rock'],True)],r); A[3].tags['genre']='Pop'; r=g(A); ok('album partage pas coche',r[0][2]==['Rock'] and not r[0][3] or r[0][2]==['Pop'] and not r[0][3],r)
B_=[mk('/m/b/1.mp3',titre='b',artiste='X feat. Y',album='Deux')]; r=g(A+B_); ok('d’apres l’artiste',r[1][2] in (['Rock'],['Pop']) and not r[1][3],r); r=g([mk('/m/c.mp3',titre='c')]); ok('sans rien',r==[('c.mp3',1,[],False)],r)
ok('vides de sens',all(C.sans_genre(x) for x in ('','Other','GENRE INCONNU','Non défini','unknown genre')) and not any(C.sans_genre(x) for x in ('Rock','R&B','ガ','Other music'))); ok('liste',len(C.GENRES)==41==len(set(map(C.cle,C.GENRES))) and 'Raï' in C.GENRES)
ok('deja utilises',C.deja_utilises([mk('a',genre=x) for x in ('Slam','slam','Slam','Other','Rock')],'genre')==['Slam','Rock'])
# vrais fichiers, dans quatre formats
R=T+'/mus'; os.makedirs(R+'/disque')
def son(p,**t): subprocess.run(['ffmpeg','-v','error','-y','-f','lavfi','-i','sine=d=1',*sum((['-metadata',f'{k}={v}'] for k,v in t.items()),[]),R+'/'+p],check=True)
son('disque/01.mp3',title='Un',artist='Lina',album='Mer',track=1,genre='Slam'); son('disque/02.mp3',title='Deux',artist='Lina',album='Mer',track=2); son('disque/03.flac',title='Trois',artist='Lina',album='Mer',track=3,genre='Unknown'); son('disque/04.ogg',title='Quatre',artist='Lina',album='Mer',track=4)
son('Zed - Loin.m4a',title='Loin',artist='Zed'); son('Zed - Tard.mp3',title='Tard',artist='Zed'); son('Bob - Seul.mp3')
H=lambda:{os.path.join(a,n):hashlib.sha256(open(os.path.join(a,n),'rb').read()).hexdigest() for a,_,ns in os.walk(R) for n in ns}
av=H(); ui.confirmer=lambda p,t,*a:(dem.append(t),rep[0])[1]; dem=[]; rep=[True]; w=ui.Fenetre(R); w.sous.isChecked() or w.regler_sous(True); w.resize(1200,700); w.show(); QTest.qWait(200); BT=w.accueil.boutons; ok('accueil',len(BT)==21 and w.accueil.verticalScrollBar().maximum()==0,(len(BT),w.accueil.verticalScrollBar().maximum())); shot(w,'y_accueil'); err=[]
def attendre(cl,f):
    def k():
        d=app.activeModalWidget()
        if not isinstance(d,cl): return QTimer.singleShot(40,k)
        try: f(d)
        except Exception as x: err.append(repr(x)); d.done(0)
    QTimer.singleShot(40,k)
clic=lambda b:QTest.mouseClick(b,Qt.LeftButton)
def un(d):
    nom=lambda:d.l[d.i].nom if d.i<len(d.l) else ''
    ok('six sans genre',len(d.l)==6 and 'Genres manquants (6)' in d.portee.currentText(),[m.nom for m in d.l]); ok('taille',d.height()<=700 and d.width()<=1100,(d.width(),d.height()))
    while nom()!='02.mp3': clic(d.b_passer)
    ok('propose d’apres l’album',d.idee=='Slam' and 'Slam' in d.choix and 'Aussi pour les 2 autres de cet album' in d.tout.text(),(d.idee,d.tout.text())); shot(d,'y_genres')
    d.tout.click(); clic(d.b_idee); ok('album entier',{os.path.basename(p):v for p,v in d.valeurs.items()}=={x:{'genre':'Slam'} for x in ('02.mp3','03.flac','04.ogg')} and nom() not in ('03.flac','04.ogg'),d.valeurs); clic(d.b_retour); ok('precedent defait tout',not d.valeurs and nom()=='02.mp3'); d.tout.click(); clic(d.b_idee)
    d.portee.setCurrentIndex(1); ok('titres manquants',[m.nom for m in d.l]==['Bob - Seul.mp3'] and d.idee=='Seul' and not d.choix,d.idee); clic(d.b_idee); d.portee.setCurrentIndex(2); ok('artiste',d.idee=='Bob' and 'Lina' in d.choix); clic(d.b_idee)
    d.portee.setCurrentIndex(0); ok('reste trois',len(d.l)==3,[m.nom for m in d.l]); 
    while nom()!='Bob - Seul.mp3': clic(d.b_passer)
    d.libre.insert('mon   genre à moi'); QTest.keyClick(d.libre,Qt.Key_Return); ok('libre, Entree ne ferme pas',d.isVisible() and {'titre':'Seul','artiste':'Bob','genre':'mon genre à moi'} in d.valeurs.values(),d.valeurs)
    d.portee.setCurrentIndex(3); d.portee.setCurrentIndex(0); ok('artiste sans album',nom().startswith('Zed') and 'l’autre de cet artiste' in d.tout.text(),d.tout.text()); QTest.keyClick(d.libre,Qt.Key_Return); ok('vide ne valide rien',d.i==0); QTest.keyClicks(d.libre,'ROCK'); QTest.keyClick(d.libre,Qt.Key_Return); ok('orthographe reprise',{'genre':'Rock'} in d.valeurs.values() and d.idee=='Rock',(d.valeurs,d.idee)); clic(d.choix['R&B']); ok('fini','fini' in d.titre.text() and not d.grille.isEnabled())
    rep[0]=False; d.reject(); ok('demande avant d’oublier',d.isVisible() and dem[-1]=='Tags non repris'); rep[0]=True; ok('rien ecrit',H()==av); d.go.click()
def mus(d):
    if d.direct is not None: pass
    def suite():
        if app.activeModalWidget() is not d: return QTimer.singleShot(40,suite)
        try: ok('a enregistrer','(6)' in d.go.text(),d.go.text()); clic(d.go); QTest.qWait(300); d.reject()
        except Exception as x: err.append(repr(x)); d.done(0)
    attendre(G.Completer,lambda c:(un(c),QTimer.singleShot(100,suite)))
attendre(QDialog,lambda d:None) if 0 else None
def premier():
    d=app.activeModalWidget()
    if isinstance(d,G.Completer): mus(d.parent())
    else: QTimer.singleShot(20,premier)
premier(); clic(BT['musique_genres']); QTest.qWait(300)
t={m.nom:m.tags for m in M.chercher(R,True)}; ok('ecrit',{k:v['genre'] for k,v in t.items()}=={'01.mp3':'Slam','02.mp3':'Slam','03.flac':'Slam','04.ogg':'Slam','Zed - Loin.m4a':t['Zed - Loin.m4a']['genre'],'Zed - Tard.mp3':t['Zed - Tard.mp3']['genre'],'Bob - Seul.mp3':'mon genre à moi'} and {t['Zed - Loin.m4a']['genre'],t['Zed - Tard.mp3']['genre']}=={'Rock','R&B'} and t['Bob - Seul.mp3']['artiste']=='Bob',{k:v['genre'] for k,v in t.items()})
ui.Fenetre.bilan=lambda *a:None; w.annuler(); ok('annule',H()==av); 
d=F.Musique(R,True,ui.confirmer,w); d.chercher(); c=O.Controler(d.portee(),d); x=[c.arbre.topLevelItem(i).text(0) for i in range(c.arbre.topLevelItemCount())]; ok('groupe dans le controle','Genres manquants (4)' in x,x); ok('repris',any(v.get('genre')=='Slam' for v in c.valeurs.values())); shot(c,'y_controle'); c.deleteLater(); d.deleteLater()
ok('exceptions',not ex and not err,(ex,err)); w.close(); shutil.rmtree(T); shutil.rmtree(_t); print(N[0],'reussis,',N[1],'echecs')
