exec(open(__file__.replace('test_24','test_ui')).read().split("for i in range(6): ph(")[0])
import hashlib, random
from PIL import ImageFilter, ImageDraw
from mediasort import musique as M, ratees, geo, lieux, menage, fmusique
et=lambda:{os.path.join(a,n):(hashlib.sha256(open(os.path.join(a,n),'rb').read()).hexdigest(),os.stat(os.path.join(a,n)).st_mtime_ns) for a,_,ns in os.walk(R) for n in ns}
son=lambda p:subprocess.run(['ffmpeg','-v','error','-i',p,'-map','0:a','-c','copy','-f','md5','-'],capture_output=True,text=True).stdout
# --- photos
def scene(g=0,k=1,fond=False):
    random.seed(4); im=Image.new('RGB',(1600,1200),(150,170,190)); d=ImageDraw.Draw(im)
    for _ in range(500): x,y=random.randrange(1600),random.randrange(1200); d.rectangle((x,y,x+random.randrange(8,90),y+random.randrange(8,90)),fill=tuple(random.randrange(256) for _ in range(3)))
    if fond: f=im.filter(ImageFilter.GaussianBlur(9)); f.paste(im.crop((500,300,1100,900)),(500,300)); im=f
    if g: im=im.filter(ImageFilter.GaussianBlur(g))
    return im.point(lambda v:v*k) if k!=1 else im
P=R+'/photos'; os.makedirs(P+'/Screenshots')
scene().save(P+'/nette.jpg'); scene(fond=True).save(P+'/portrait.jpg'); scene(7).save(P+'/floue.jpg'); scene(k=.12).save(P+'/noire.jpg'); scene().save(P+'/Screenshot_2024-01-02.png'); scene().save(P+'/Screenshots/x.png'); scene().save(P+"/Capture d’écran du 2024.png"); open(P+'/casse.jpg','wb').write(b'\xff\xd8zz')
Image.new('RGBA',(400,400),(0,0,0,0)).save(P+'/logo.png'); scene().save(P+'/nuit.jpg'); im=scene(k=.05); ImageDraw.Draw(im).rectangle((0,0,1600,90),fill=(250,240,200)); [ImageDraw.Draw(im).line((x,0,x,90),fill=(0,0,0)) for x in range(0,1600,9)]; im.save(P+'/nuit.jpg')
r,b,n=ratees.chercher(P); G={os.path.basename(p):g for p,g,_ in r}; ok('ratees',G=={'floue.jpg':'floue','noire.jpg':'sombre','Screenshot_2024-01-02.png':'capture','x.png':'capture','Capture d’écran du 2024.png':'capture'} and n==1,(G,n))
ok('non captures',not any(ratees.est_capture('/a/'+x) for x in ('IMG_1.jpg','capture-dragon.jpg','ecran.jpg')))
# --- villes
ok('villes',geo.chercher('londres')[0][1]=='GB' and geo.chercher('Vienne, France')[0][1]=='FR' and geo.chercher('st denis') and geo.chercher('zzzz')==[]); ok('coord',geo.coordonnees('48,85 2,29')==(48.85,2.29) and geo.coordonnees('48 N, 2.5 O')==(48,-2.5) and geo.coordonnees('95, 2') is None)
V=R+'/voyage'; os.makedirs(V)
ph(V+'/a.jpg','2019:07:14 10:00:00',45.9,6.12); ph(V+'/b.jpg','2019:07:14 11:00:00'); ph(V+'/c.jpg','2019:07:14 18:00:00'); Image.new('RGB',(300,200),'red').save(V+'/d.png'); Image.new('RGB',(300,200),'red').save(V+'/e.webp'); Image.new('RGB',(300,200),'red').save(V+'/g.gif')
for e in ('mp4','mov'): subprocess.run(['ffmpeg','-v','error','-f','lavfi','-i','testsrc=d=1:s=160x120:r=5','-pix_fmt','yuv420p',f'{V}/v.{e}'],check=True)
av=et(); L=core.analyser(V); N2={f.nom:f for f in L}; I=lieux.suggestions([f for f in L if not f.gps],L); ok('proposition 3 h',[os.path.basename(p) for p in I]==['b.jpg'],I)
px=Image.open(V+'/b.jpg').tobytes(); lot=[(f,-33.8688,-151.2093 if f.nom=='c.jpg' else 151.2093) for f in L if f.nom!='a.jpg']+[(N2['a.jpg'],1,1)]
n,e=lieux.appliquer(lot); ok('lieux ecrits',n==6 and len(e)==2 and 'a.jpg' in e[1],(n,e)); L=core.analyser(V); ok('relus',all(abs(f.gps[0]+33.8688)<1e-3 for f in L if f.nom not in ('a.jpg','g.gif')) and {f.nom:f for f in L}['c.jpg'].gps[1]<0 and abs(N2['a.jpg'].gps[0]-45.9)<.01,[(f.nom,f.gps) for f in L]); ok('image et date intactes',Image.open(V+'/b.jpg').tobytes()==px and all(av[f.chemin][1]==os.stat(f.chemin).st_mtime_ns for f in L) and {f.nom:f for f in L}['b.jpg'].prise==dt.datetime(2019,7,14,11))
print(core.annuler(core.dernier_journal())); ok('lieux annules',et()==av)
# --- musique
Z=R+'/musique'; os.makedirs(Z+'/Nena/1983 - Album A')
C={'mp3':'libmp3lame','m4a':'aac','flac':'flac','ogg':'libvorbis','opus':'libopus','wma':'wmav2','wav':'pcm_s16le','aac':'aac'}
for i,(x,c) in enumerate(C.items(),1): subprocess.run(['ffmpeg','-v','error','-f','lavfi','-i',f'sine=f={300+i*50}:d=1:r=48000','-c:a',c,'-metadata','comment=garde moi',f'{Z}/{i:02} - Édith Piaf - Titre {x}.{x}'],check=True)
subprocess.run(['ffmpeg','-v','error','-f','lavfi','-i','sine=d=1','-c:a','libmp3lame','-metadata','title=AC: "Un" / Deux?','-metadata','artist=AC/DC','-metadata','track=3/12','-metadata','genre=Rock','-id3v2_version','3',Z+'/Nena/1983 - Album A/piste.mp3'],check=True)
open(Z+'/Nena/1983 - Album A/piste.lrc','w').write('la'); open(Z+'/faux.mp3','wb').write(b'zz'*50)
av=et(); L=M.chercher(Z); ok('lus',len(L)==10 and sum(m.lisible for m in L)==8,[(m.nom,m.probleme) for m in L if not m.lisible]); D={m.nom:m for m in L}; p=D['piste.mp3']; ok('tags lus',p.tags['piste']=='3' and p.tags['artiste']=='AC/DC' and p.tags['genre']=='Rock',p.tags)
s0={m.chemin:son(m.chemin) for m in L if m.lisible}
for m in L:
    if m.lisible and m is not p: m.tags.update(M.depuis_nom(m.chemin)); m.tags.update(album='Été : 1983',annee='1983',artiste_album='Piaf',genre='Chanson')
p.tags.update(piste='4',genre='')
n,k,e=M.appliquer(L); ok('ecrits',n==8 and not e,(n,e)); L=M.chercher(Z); D={m.nom:m for m in L}
ok('relus',all({c:v for c,v in m.tags.items() if v and c!='commentaire'}=={'titre':f'Titre {m.chemin[-4:].strip(".")}','artiste':'Édith Piaf','album':'Été : 1983','artiste_album':'Piaf','annee':'1983','piste':m.nom[1],'genre':'Chanson'} or m.nom=='piste.mp3' for m in L if m.lisible),[m.tags for m in L if m.lisible]); ok('total de pistes garde',M.mutagen.File(D['piste.mp3'].chemin).tags['TRCK'].text==['4/12'] and D['piste.mp3'].tags['genre']==''); ok('version 2.3',M.mutagen.File(D['piste.mp3'].chemin).tags.version[:2]==(2,3))
ok('son intact',all(son(c)==h for c,h in s0.items())); ok('autres tags gardes',b'garde moi' in open([m.chemin for m in L if m.nom.endswith('flac')][0],'rb').read()); ok('dates gardees',all(os.stat(c).st_mtime_ns==av[c][1] for c in av))
pl=M.planifier(L,'{piste} - {titre}',Z); n,k,e=M.appliquer(L,pl,vider=Z); ok('ranges',k==len(pl)==8 and not e,(k,len(pl),e)); T2=sorted(os.path.relpath(c,Z) for c in et() if c.startswith(Z)); print(T2); ok('noms',"Piaf/Été -1983/01 - Titre mp3.mp3" in T2 or 'Piaf/Été - 1983/01 - Titre mp3.mp3' in T2); ok('paroles suivent',any(x.startswith('AC-DC') and x.endswith('.lrc') for x in T2)); ok('dossier vide retire',not os.path.exists(Z+'/Nena'))
for _ in range(2): print(core.annuler(core.dernier_journal()))
ok('musique annulee',et()==av)
for n_,w_ in {'01 - Imagine':('1','','Imagine'),'Lennon - Imagine':('','Lennon','Imagine'),'7 Seconds':('','','7 Seconds'),'Peut-être':('','','Peut-être'),'Jay-Z - 99 Problems':('','Jay-Z','99 Problems')}.items(): x=M.depuis_nom(f'/x/{n_}.mp3'); ok('nom '+n_,(x.get('piste',''),x.get('artiste',''),x.get('titre',''))==w_,x)
y=[M.Morceau(f'/x/{i}.mp3',tags={'titre':i,'artiste':i,'album':'Best'}) for i in 'abc']; ok('compilation',M.planifier(y,'','/d')['/x/a.mp3']=='/d/Artistes divers/Best/a.mp3' and M.planifier(y[:2],'','/d')['/x/a.mp3']=='/d/a/Best/a.mp3'); ok('sans titre',M.composer(M.Morceau('/x/a.mp3',tags={'artiste':'x'}),'{artiste} - {titre}')==''); y=[M.Morceau(f'/x/{i}.mp3',tags={'titre':'T'}) for i in 'ab']; ok('homonymes',list(M.planifier(y,'{titre}').values())==['/x/T.mp3','/x/T (2).mp3'])
# --- fenetres
app=QApplication([]); app.setStyle('Fusion'); pf=app.font(); pf.setPointSizeF(10.5); app.setFont(pf)
ui.confirmer=lambda *a:True; msgs=[]; ui.Fenetre.bilan=lambda s,t,e:msgs.append((t,e)); doublons.demander_retrait=lambda *a:True; jet=[]; doublons.retirer=lambda p,d:(jet.append(p),os.rename(p,T+'/'+os.path.basename(p)))
w=ui.Fenetre(R); w.resize(1200,730); w.show()
exec('def att'+open(__file__.replace('test_24','test_simple')).read().split('def att')[1].split("B=w.accueil")[0])
B=w.accueil.boutons; clic=lambda b:QTest.mouseClick(b,Qt.LeftButton); shot(w,'s_accueil'); ok('accueil sans defilement',w.accueil.verticalScrollBar().maximum()==0,w.accueil.verticalScrollBar().maximum()); ok('nombre de boutons, quatre sections',len(B)==19 and [f.findChild(QLabel).text() for f in w.accueil.findChildren(QFrame,'section')]==['Dossier et bilan','Tous les fichiers','Images et vidéos','Musique'])
os.truncate(R+'/gros.mp4',0) if 0 else open(R+'/VID_20150101_101010.mp4','wb').truncate(30<<20); open(R+'/gros.iso','wb').truncate(9<<20)
def g(d):
    ok('gros',[d.arbre.topLevelItem(i).text(0) for i in range(d.arbre.topLevelItemCount())]==['VID_20150101_101010.mp4','gros.iso']); ok('rien coche',not d.coches() and not d.b_jeter.isEnabled()); d.vieilles.click(); ok('vieilles',d.arbre.topLevelItemCount()==1); d.arbre.topLevelItem(0).setCheckState(0,Qt.Checked); shot(d,'s_place'); d.b_jeter.click(); ok('jete',len(jet)==1 and d.modifie and d.arbre.topLevelItemCount()==0,jet)
modal(lambda:clic(B['place']),g); os.remove(R+'/gros.iso')
modal(lambda:clic(B['ratees']),lambda d:(ok('groupes',d.arbre.topLevelItemCount()==3 and not d.coches()),d.arbre.setCurrentItem(d.arbre.topLevelItem(0).child(0)),shot(d,'s_ratees')))
av=et()
def g(d):
    ok('sans lieu',len(d.f)>=7); d.b_idees.click(); ok('proposition',len(d.choix)==1); d.saisie.setText('Annecy'); QTest.qWait(700); d.arbre.clearSelection(); d.arbre.topLevelItem(0).setSelected(True); d.arbre.topLevelItem(1).setSelected(True); d.b_donner.click(); ok('attribues',len(d.choix)==3,d.choix); shot(d,'s_lieu'); d.go.click()
modal(lambda:(clic(B['lieu']),att(lambda:bool(msgs))),g); ok('inscrits',msgs and msgs[-1]==('Lieu inscrit dans 3 fichier(s).',[]),msgs); w.annuler(); QTest.qWait(300); att(lambda:not w.fil); ok('lieu annule',et()==av)
def g(d):
    ok('lignes',d.table.rowCount()==10); QTimer.singleShot(150,lambda:(lambda x:(shot(x,'s_noms'),x.go.click()))(app.activeModalWidget())); d.b_noms.click(); QTest.qWait(200); ok('a enregistrer','(8)' in d.go.text() or '(7)' in d.go.text(),d.go.text())
    d.table.selectRow(0); x=d.fiche.champs['genre']; x.setFocus(); QTest.keyClicks(x,'Rock'); QTest.keyClick(x,Qt.Key_Return); shot(d,'s_musique'); QTimer.singleShot(150,lambda:(lambda x:(shot(x,'s_ranger'),x.go.click()))(app.activeModalWidget())); d.b_ranger.click(); QTest.qWait(1500); print(d.info.text()); ok('range fenetre',os.path.isdir(R+'/Édith Piaf'),os.listdir(R)); d.go.isEnabled() and d.go.click()
modal(lambda:clic(B['musique']),g)
for c,t in (('musique_noms','Renommer d’après les tags'),('musique_ranger','Ranger par artiste et album')):
    vus=[]
    def g(d):
        QTest.qWait(50); x=app.activeModalWidget(); vus.append(x.windowTitle()); x.reject()
        y=[z for z in app.topLevelWidgets() if isinstance(z,fmusique.Musique) and z.isVisible()]; QTimer.singleShot(0,y[0].reject)
    modal(lambda:clic(B[c]),g); ok(c,vus==[t],vus)
while core.dernier_journal(): print(core.annuler(core.dernier_journal()))
ok('tout annule',et()==av)
ok('exceptions',not ex,ex); w.close(); shutil.rmtree(T); print(N[0],'reussis,',N[1],'echecs')
