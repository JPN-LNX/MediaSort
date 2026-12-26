# 3.0 : assistant « Grand ménage », de bout en bout avec les vrais outils
import os, sys, tempfile, json
_t=tempfile.mkdtemp(prefix='h',dir=os.path.expanduser('~/w'))
if 'MS' not in os.environ: os.environ['MS']=os.path.expanduser('~/w/src')
exec(open(__file__.replace('test_30','test_ui')).read().split("app=QApplication")[0])
from mediasort import assistant as AS, fcopie as FC, frassembler as FR, doublons, menage, outils, copie as C
from PIL import Image
def shot(o,n): QTest.qWait(150); o.grab().save(f'{OUT}/{n}.png')
app=QApplication([]); app.setStyle('Fusion'); pf=app.font(); pf.setPointSizeF(10.5); app.setFont(pf)
D=T+'/Vrac'; K=T+'/usb'; os.makedirs(K)
def ph(p,s): os.makedirs(os.path.dirname(D+'/'+p),exist_ok=True); im=Image.effect_noise((400,300),40+s).convert('RGB'); im.save(D+'/'+p)
ph('a/IMG_20200101_101010.jpg',1); ph('b/c/IMG_20210615_111111.jpg',2); ph('b/IMG_20220202_121212.jpg',3); shutil.copy2(D+'/a/IMG_20200101_101010.jpg',D+'/b/copie.jpg'); open(D+'/b/lettre.txt','w').write('bonjour'); os.utime(D+'/b/IMG_20220202_121212.jpg',(1e9,1e9))
def et(r=D): return sorted(open(os.path.join(a,n),'rb').read() for a,_,ns in os.walk(r) for n in ns)
av=et(); C.disques=lambda:[('USB',K,1<<34)]; C.meme_disque=lambda *a:False
dem=[]; rep=[True]; ui.confirmer=lambda p,t,*a:(dem.append(t),rep[0])[1]; msgs=[]; ui.Fenetre.bilan=lambda s,t,e:msgs.append((t,e)); jet=[]
def corb(p): jet.append(p); os.remove(p)
doublons.corbeille=corb
w=ui.Fenetre(D); w.sous.isChecked() and w.regler_sous(False); w.resize(1200,700); w.show(); QTest.qWait(200); BT=w.accueil.boutons; ok('accueil',len(BT)==21 and w.accueil.verticalScrollBar().maximum()==0,(len(BT),w.accueil.verticalScrollBar().maximum())); shot(w,'w_accueil')
err=[]; vus=[]; suite=[]
def pas():
    if not suite: return
    d=app.activeModalWidget(); cl,f=suite[0]
    if isinstance(d,cl) and d.isVisible():
        suite.pop(0); vus.append(cl.__name__); QTimer.singleShot(60,pas)
        try: f(d)
        except Exception as x: err.append(f'{cl.__name__} {len(vus)} {x!r}'); d.done(0)
        return
    QTimer.singleShot(40,pas)
A=AS.Assistant; H=lambda d,c:d.lignes[c]
def a0(d):
    ok('premiere etape',d.suivi.suivante()=='copie' and d.suivi.dossier==D and not H(d,'copie')[3].isHidden() and H(d,'dates')[3].isHidden()); shot(d,'w_menage0'); ok('taille',d.height()<=700,d.height())
    rep[0]=False; dem.clear(); H(d,'doublons')[4].click(); ok('averti sans sauvegarde',dem==['Pas de sauvegarde'] and d.isVisible()); H(d,'copie')[3].click(); ok('passer la sauvegarde avertit aussi',dem==['Pas de sauvegarde']*2 and not d.suivi.faits); rep[0]=True; H(d,'copie')[4].click()
def sv0(d): ok('source',d.source.text()==D); d.reject()
def a1(d): ok('fermee sans copier : pas faite',d.suivi.suivante()=='copie'); H(d,'copie')[4].click()
def sv(d): d.lister(K); d.go.click(); d.go.click(); ok('sauvegarde complete',d.complete); d.reject()
def a2(d): ok('sauvegarde notee',d.suivi.suivante()=='rassembler' and H(d,'copie')[1].text()=='✓'); dem.clear(); H(d,'rassembler')[4].click(); ok('plus d’avertissement',not dem)
def ra(d): ok('racine limitee au dossier',d.racines==[D] and d.dest.text()==D+'/Tout rassemblé',(d.racines,d.dest.text())); d.petites.setChecked(False); d.go.click()
def a3(d): ok('cible suivie',d.suivi.cible()==D+'/Tout rassemblé' and d.suivi.suivante()=='doublons',d.suivi.etat); ok('rien perdu',et()==av); d.reject()
suite[:]=[(A,a0),(FC.FaireSauvegarde,sv0),(A,a1),(FC.FaireSauvegarde,sv),(A,a2),(FR.Rassembler,ra),(A,a3)]; pas(); QTest.mouseClick(BT['menage'],Qt.LeftButton); ok('chaine 1',not suite and not err,(vus,err))
# fermé puis rouvert : reprise ; l'avancement survit à un autre dossier à l'écran
w.choisir(K)
def a4(d): ok('reprise',d.suivi.dossier==D and d.suivi.suivante()=='doublons',d.suivi.tous); H(d,'doublons')[4].click()
def do(d): ok('doublons au bon endroit',d.parent().racine==D+'/Tout rassemblé',d.parent().racine); shot(d,'w_doublons'); d.reject()
def a5(d): H(d,'ratees')[3].click(); ok('passee',d.suivi.faits['ratees']==AS.PASSEE and d.suivi.suivante()=='dates'); shot(d,'w_menage'); H(d,'dates')[4].click()
def co(d): ok('corrections',True); d.reject()
def a6(d): ok('dates notees',d.suivi.suivante()=='ranger',d.suivi.faits); H(d,'ranger')[4].click()
def rg(d): ok('ranger dans le bon dossier',d.racine==D+'/Tout rassemblé'); d.go.click()
def a7(d): ok('termine',d.suivi.suivante()=='' and 'terminé' in d.fin.text(),d.suivi.faits); shot(d,'w_fin'); H(d,'copie')[4].click()
def sv2(d):
    d.lister(K); d.go.click(); g=[t.genre for t in d.plan.taches]; ok('seconde sauvegarde sans recopie',g and set(g)=={C.DEPLACE},d.plan.taches); d.go.click(); ok('complete 2',d.complete); d.reject()
def a8(d): d.b_zero.click(); ok('recommencer',not d.suivi.faits and d.suivi.suivante()=='copie'); d.reject()
suite[:]=[(A,a4),(doublons.Doublons,do),(A,a5),(outils.Corrections,co),(A,a6),(outils.Ranger,rg),(A,a7),(FC.FaireSauvegarde,sv2),(A,a8)]; pas(); QTest.mouseClick(BT['menage'],Qt.LeftButton)
t=time.time()
while suite and time.time()-t<30: QTest.qWait(50)
ok('chaine 2',not suite and not err,(vus,[c.__name__ for c,_ in suite],err)); QTest.qWait(200); ok('rien perdu 2',et()==av and not jet,(len(et()),jet)); ok('ranges par annee',os.path.isdir(D+'/Tout rassemblé/2021'),os.listdir(D+'/Tout rassemblé')); ok('sauvegarde fidele',[x for x in et(C.cible(D,K)) if not x.startswith(b'{"source')]==av)
for _ in range(2): w.annuler()
ok('annulation',os.path.exists(D+'/b/c/IMG_20210615_111111.jpg') and et()==av and not os.path.exists(D+'/Tout rassemblé/2021'))
# fichier d'avancement abîmé
for x in ('','[]','{"dernier":3,"dossiers":{"/x":5}}','{"dernier":"/rien","dossiers":{}}'): open(AS._fichier(),'w').write(x); s=AS.Suivi(D); ok('suivi abime',s.dossier==D and s.suivante()=='copie')
ok('exceptions',not ex and not err,(ex,err)); w.close(); shutil.rmtree(T); shutil.rmtree(_t); print(N[0],'reussis,',N[1],'echecs')
