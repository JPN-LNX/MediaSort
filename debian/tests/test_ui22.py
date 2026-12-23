src=open(__file__.replace('test_ui22','test_simple')).read(); exec(src.split("ok('accueil sans lecture'")[0].replace("__file__.replace('test_simple','test_ui')","__file__.replace('test_ui22','test_ui')"))
im=Image.open(R+'/x.jpg'); from PIL import ImageFilter
for n,g in (('bras',None),('flou',2)):
    j=im.filter(ImageFilter.GaussianBlur(g)) if g else im; j.save(f'{R}/x_{n}.jpg',quality=97)
t=open(R+'/x.jpg','rb').read(); open(R+'/coupe.jpg','wb').write(t[:len(t)//2])
et=[]
def bil(suite):
    def g(d): ok('titre bilan',d.windowTitle()=='Bilan du dossier',d.windowTitle()); att(lambda:not d.fil); suite(d)
    return g
# bilan -> doublons -> corbeille -> retour au bilan
from mediasort.bilan import Bilan
seq=[]
def pilote():
    d=app.activeModalWidget()
    if d is None or getattr(d,'vu',0): return
    if isinstance(d,Bilan):
        if d.fil: return
        d.vu=1; seq.append([d.lignes[c][1].text() for c in ('dates','doublons','abimes')]); k=len(seq)
        if k==1: shot(d,'h_bilan'); d.lignes['doublons'][2].click()
        elif k==2: d.lignes['abimes'][2].click()
        else: d.lignes['dates'][2].click()
    elif isinstance(d,doublons.Doublons):
        d.vu=1; seqd.append(len(d.groupes())); d.tout(True); doublons.demander_retrait=lambda *a:True; doublons.corbeille=os.remove; d.retirer(False); d.reject()
    elif isinstance(d,outils.Abimes): d.vu=1; seqa.append(d.arbre.topLevelItemCount()); d.reject()
seqd,seqa=[],[]; tm=QTimer(); tm.timeout.connect(pilote); tm.start(60)
clic(w.accueil.bilan); att(lambda:w.mode=='dates' and len(seq)>=3); tm.stop(); print(seq)
ok('enchainement',len(seq)==3 and seqd==[3] and seqa==[1],(len(seq),seqd,seqa)); ok('doublons 3 puis 1','3 copie' in seq[0][1] and '1 copie' in seq[1][1],seq); ok('abime vu','1 fichier(s) abîmé' in seq[0][2]); ok('meme nombre a l ecran',f'<b>{w.filtre.rowCount()} date' in seq[0][0],(w.filtre.rowCount(),seq[0][0]))
clic(w.b_retour)
# semblables et comparaison
def comp(c):
    shot(c,'i_comparer'); ok('proposee a gauche','Proposée' in c.textes[0].text(),c.textes[0].text()); QTest.mouseClick(c.vues[0],Qt.LeftButton,pos=QPoint(200,150)); ok('zoom double',c.vues[1].point is not None); shot(c,'j_zoom')
    s=0
    while c.isVisible() and s<30: s+=1; c.b_gauche.click()
def g(d):
    d.fil and d.b_go.click(); att(lambda:not d.fil); d.images.setChecked(True); d.chercher(); att(lambda:not d.fil); ok('groupe semblable',d.b_comparer.isEnabled()); QTimer.singleShot(200,lambda:comp(app.activeModalWidget())); d.b_comparer.click(); att(lambda:d.isActiveWindow() or True)
    ok('choix coches',d.coches() and all(any(e.checkState(0)!=Qt.Checked for e in d.enfants(h)) for h in d.groupes()),len(d.coches())); shot(d,'k_apres')
modal(lambda:clic(B['doublons']),g)
ok('exceptions',not ex,ex); w.close(); shutil.rmtree(T); print(N[0],'reussis,',N[1],'echecs')
