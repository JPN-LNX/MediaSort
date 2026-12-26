exec(open(__file__.replace('test_26','test_ui')).read().split("for i in range(6): ph(")[0])
import hashlib, io, json, threading, time
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import urlparse, parse_qs
from PyQt5.QtWidgets import QCheckBox
from mediasort import musique as M, nettoyage as NE, controle as C, musicbrainz as B, fmusique as F, fmusique_outils as O
et=lambda:{os.path.join(a,n):(hashlib.sha256(open(os.path.join(a,n),'rb').read()).hexdigest(),os.stat(os.path.join(a,n)).st_mtime_ns) for a,_,ns in os.walk(R) for n in ns}
son=lambda p:subprocess.run(['ffmpeg','-v','error','-i',p,'-map','0:a','-c','copy','-f','md5','-'],capture_output=True,text=True).stdout
def png(c,mode='RGB',s=(1500,1500)): b=io.BytesIO(); Image.new(mode,s,c).save(b,'PNG'); return b.getvalue()
I1,I2=M.preparer_image(png('red')),M.preparer_image(png((0,0,255,128),'RGBA',(600,300)))
# --- faux serveur MusicBrainz
VU=[]; ETAT={'surcharge':1,'image':True}
ac=lambda n,i='x':[{'name':n,'joinphrase':'','artist':{'id':i,'name':n}}]
REL={'id':'11111111-1111-1111-1111-111111111111','title':'Été 83','artist-credit':ac('Édith Piaf'),'date':'1990-05-01','country':'FR','status':'Official','label-info':[{'label':{'name':'Pathé'}}],'media':[{'position':1,'format':'CD','track-count':3}],'track-count':3,'score':100}
DET={**REL,'release-group':{'id':'22222222-2222-2222-2222-222222222222','first-release-date':'1983','genres':[{'name':'chanson','count':3},{'name':'pop','count':1}]},'media':[{'position':1,'format':'CD','track-count':3,'tracks':[{'position':i,'number':str(i),'title':t,'length':1000,'artist-credit':ac('Édith Piaf')} for i,t in enumerate(('La Foule','Milord','Padam padam'),1)]}]}
class S(BaseHTTPRequestHandler):
    def log_message(s,*a): pass
    def rep(s,c,b=b'',**h): s.send_response(c); [s.send_header(k,v) for k,v in h.items()]; s.send_header('Content-Length',str(len(b))); s.end_headers(); s.wfile.write(b)
    def do_GET(s):
        u=urlparse(s.path); q=parse_qs(u.query); VU.append((time.monotonic(),u.path,q,dict(s.headers)))
        if u.path.startswith('/art/'): return s.rep(307,Location='/img') if ETAT['image'] and 'release-group' in u.path else s.rep(404)
        if u.path=='/img': return s.rep(200,png('green'))
        if ETAT.get('coupe'): ETAT['coupe']-=1; s.close_connection=True; s.connection.shutdown(2); return
        if ETAT['surcharge']: ETAT['surcharge']-=1; return s.rep(503)
        if u.path=='/ws/release': r={'releases':[] if 'zzz' in q['query'][0] else [{**REL,'id':REL['id'][:-1]+'2','track-count':14,'title':'Été 83 (long)'},REL]}
        elif u.path=='/ws/recording': r={'recordings':[{'title':'Milord','score':90,'artist-credit':ac('Édith Piaf'),'releases':[{'id':REL['id'],'title':'Été 83','media':REL['media']}]}]}
        else: r=DET
        s.rep(200,json.dumps(r).encode())
V=HTTPServer(('127.0.0.1',0),S); threading.Thread(target=V.serve_forever,daemon=True).start(); base=f'http://127.0.0.1:{V.server_port}'; B.API,B.POCHETTES=base+'/ws',base+'/art'; os.environ['no_proxy']='127.0.0.1'
# --- fichiers
Z=R+'/musique/Piaf'; os.makedirs(Z)
CO={'mp3':'libmp3lame','m4a':'aac','flac':'flac','ogg':'libvorbis','opus':'libopus','wma':'wmav2','wav':'pcm_s16le'}
for i,(x,c) in enumerate(CO.items(),1): subprocess.run(['ffmpeg','-v','error','-f','lavfi','-i',f'sine=f={300+i*50}:d=1:r=48000','-c:a',c,*(['-id3v2_version','3'] if x=='mp3' else []),f'{Z}/{i:02} - {x}.{x}'],check=True)
av=et(); s0={p:son(p) for p in av}; vide=dict.fromkeys(M.CHAMPS,'')
T0=dict(titre='Été',artiste='A/B',album='X',artiste_album='Y',annee='1999',piste='3',total='12',disque='2',genre='Rock',compositeur='Zoé',editeur='Lab',tempo='120',compilation='1',commentaire='com 日本',paroles='ligne 1\nligne 2 é')
L=M.chercher(R)
for m in L: m.tags=dict(T0); m.image=I1
n,k,e=M.appliquer(L); ok('ecrits',n==7 and not e,(n,e)); L=M.chercher(R); ok('relus',all(m.tags==T0 and m.pochette and M.pochette(m.chemin)==I1 for m in L),[(m.nom,{c:m.tags[c] for c in T0 if m.tags[c]!=T0[c]}) for m in L]); ok('son intact',all(son(p)==h for p,h in s0.items())); ok('dates gardees',all(os.stat(p).st_mtime_ns==x[1] for p,x in av.items()))
ok('image vue par ffmpeg',all('video' in subprocess.run(['ffprobe','-v','error','-show_entries','stream=codec_type','-of','csv=p=0',m.chemin],capture_output=True,text=True).stdout for m in L)); ok('v2.3 gardee',M.mutagen.File([m.chemin for m in L if m.nom.endswith('mp3')][0]).tags.version[:2]==(2,3))
a=M.mutagen.File([m.chemin for m in L if m.nom.endswith('mp3')][0]); a.tags.add(M.id3.COMM(encoding=3,lang='eng',desc='iTunNORM',text=['0001'])); a.tags.add(M.id3.TXXX(encoding=3,desc='perso',text=['x'])); a.save(v2_version=3)
for m in L: m.tags.update(piste='4',paroles='',compilation='',commentaire='autre',disque='',editeur='Neuf'); m.image=I2
n,k,e=M.appliquer(L); ok('reecrits',n==7 and not e,e); L=M.chercher(R); ok('seconds',all((m.tags['piste'],m.tags['total'],m.tags['paroles'],m.tags['compilation'],m.tags['commentaire'],m.tags['disque'],m.tags['editeur'])==('4','12','','','autre','','Neuf') and M.pochette(m.chemin)==I2 for m in L))
a=M.mutagen.File([m.chemin for m in L if m.nom.endswith('mp3')][0]); ok('tags inconnus gardes','COMM:iTunNORM:eng' in a.tags and 'TXXX:perso' in a.tags,list(a.tags))
for m in L: m.image=b''
M.appliquer(L); ok('images retirees',not any(m.pochette for m in M.chercher(R)))
for _ in range(3): core.annuler(core.dernier_journal())
f=et(); ok('trois annulations, sauf le fichier changé entre-temps par un autre logiciel',[os.path.basename(p) for p in av if f.get(p)!=av[p]]==['01 - mp3.mp3']); subprocess.run(['ffmpeg','-v','error','-y','-f','lavfi','-i','sine=d=1:r=48000','-c:a','libmp3lame',Z+'/01 - mp3.mp3'],check=True)
ko=0
try: M.preparer_image(b'zz')
except ValueError: ko=1
ok('pas une image',ko and max(Image.open(io.BytesIO(I1)).size)==1200)
for c,v in (('piste','a'),('tempo','1000'),('annee','83')):
    try: M.verifier(c,v); ok('refus '+c,0)
    except ValueError: ok('refus '+c,1)
# --- nettoyage
mk=lambda n,**t:M.Morceau(n,tags={**vide,**t},origine={**vide,**t})
for v,w_ in {"L'ÉTÉ INDIEN":"L'Été Indien",'ne me quitte pas':'Ne Me Quitte Pas','AC/DC':'AC/DC','T.N.T.':'T.N.T.','Rocky IV':'Rocky IV','JEAN-JACQUES GOLDMAN':'Jean-Jacques Goldman',"don't stop":"Don't Stop","o'brien":"O'Brien",'paul McCartney':'Paul McCartney','vivre dans la rue':'Vivre dans la Rue','le ii':'Le Ii'}.items(): r=NE.majuscules(v,NE.MOTS); ok('maj '+v,r==w_,r)
r=NE.nettoyer([mk('/a/2.mp3',titre=' Le_titre  ( live ) [Official Video]',artiste='Untel ft. Bob'),mk('/a/10.mp3',titre='B',artiste='C')],NE.Options(numeroter=True)); ok('nettoyer',r=={'/a/2.mp3':{'titre':'Le titre (live) (feat. Bob)','artiste':'Untel','piste':'1','total':'2'},'/a/10.mp3':{'piste':'2','total':'2'}},r)
r=NE.nettoyer([mk('/a/2.mp3',titre='A.b\\1 a.B',artiste='a.b')],NE.Options(champs=('titre',),chercher='a.b',remplacer='\\1')); ok('remplacer',r=={'/a/2.mp3':{'titre':'\\1\\1 \\1'}},r); ok('rien a nettoyer',NE.nettoyer([mk('/a/1.mp3',titre='Propre (Live)',artiste='X')],NE.Options())=={})
# --- controle
G=lambda l:[(c.groupe,[a for a,_ in c.choix],c.cochee) for c in C.controler(l)]
y=[mk(f'/a/{i:02} - x.mp3',titre='t',artiste=a,artiste_album='Z',album='Best',annee=an,piste=str(p)) for i,(a,an,p) in enumerate((('Beyoncé','2001',1),('Beyonce','2001',2),('Beyoncé','2002',2),('Beyoncé','',5)),1)]; y[0].pochette=True; r=G(y)
ok('ecritures',(C.ECRITURES,['Beyoncé','Beyonce'],True) in r,r); ok('annees',(C.ANNEES,['2001','2002'],True) in r); ok('doublon sans numeros sûrs' ,any(g==C.PISTES and x for g,_,x in r)); ok('pochette a copier',(C.POCHETTES,['Celle des autres morceaux de l’album'],True) in r); ok('absentes',any('3, 4' in c.texte for c in C.controler(y)),[c.texte for c in C.controler(y)])
ok('japonais distinct',C.cle('ガ')!=C.cle('カ') and C.cle('Simon & Garfunkel')==C.cle('simon and garfunkel') and C.cle('!!!')); y=[mk(f'/b/{i}.mp3',titre='t',artiste=a,album='Best',piste=str(i)) for i,a in enumerate('abc',1)]; r=G(y); ok('artistes divers',(C.ALBUMS,['Artistes divers'],True) in r,r); y=[mk(f'/b/{i:02} - T{i}.mp3',titre=f'T{i}',artiste='a',artiste_album='a',album='B',annee='2000',genre='Rock',piste=str(i)) for i in (1,2,3)]; [setattr(m,'pochette',True) for m in y]; ok('album sain',C.controler(y)==[],G(y)); y[1].tags['titre']=''; r=C.controler(y); ok('manquant',len(r)==1 and r[0].choix[0][1]=={y[1].chemin:{'titre':'T2'}},r); ok('mille artistes rapide',(lambda t:(C.controler([mk(f'/{i%50}/{i}.mp3',titre=f't{i}',artiste=f'a{i}',album=f'b{i%50}',piste=str(i%99+1)) for i in range(5000)]),time.time()-t)[1])(time.time())<4)
# --- MusicBrainz
r=B.chercher('Édith "Piaf"','Été 83',nombre=3); ok('recherche',[x.nb_pistes for x in r]==[3,14] and r[0].editeur=='Pathé',r); ok('surcharge reessayee',len(VU)==2 and VU[1][0]-VU[0][0]>=1); ok('requete',VU[1][2]['query']==['artist:"Édith \\"Piaf\\"" AND release:"Été 83"'] and set(VU[1][2])=={'query','limit','fmt'},VU[1][2]); ok('agent joignable',VU[1][3]['User-Agent']==B.AGENT and 'github.com/JPN-LNX/MediaSort' in B.AGENT and ui.VERSION in B.AGENT)
d=B.detail(r[0]); ok('detail',(d.annee,d.genre,d.editeur,len(d.pistes),d.pistes[1].titre)==('1983','Chanson','Pathé',3,'Milord'),d); ok('pochette du groupe',Image.open(io.BytesIO(B.pochette(d))).size==(1200,1200)); ok('une par seconde',VU[2][0]-VU[1][0]>=1)
r=B.chercher('Zz','zzz (x)'); ok('rien, deux essais',r==[] and VU[-1][2]['query']==['artist:(Zz) AND release:(zzz x)'],VU[-1][2]); r=B.chercher('Piaf','',titre='Milord'); ok('par titre',[x.album for x in r]==['Été 83'] and VU[-1][2]['query']==['artist:"Piaf" AND recording:"Milord" AND status:official'],VU[-1][2])
ETAT.update(surcharge=2,coupe=2); n0=len(VU); t=time.time(); r=B.chercher('Piaf','Été 83'); ok('insiste',len(r)==2 and len(VU)-n0==5 and time.time()-t>9,(len(VU)-n0,time.time()-t))
ETAT.update(surcharge=99); t=time.time()
try: B.chercher('Piaf','Été 83',stop=lambda:time.time()-t>2); ok('arret',0)
except B.Injoignable as e: ok('arret',time.time()-t<3 and 'arrêtée' in str(e))
ETAT.update(surcharge=0); d_=B._demander
def faux(c,stop=None,**q): rg=lambda i,p='Album',s=(): {'id':i,'primary-type':p,'secondary-types':list(s)}; e=lambda i,g,st='Official',dt='2000': {'id':i,'title':i,'status':st,'date':dt,'release-group':g,'track-count':9}; return {'recordings':[{'score':100,'releases':[e('pirate',rg('g0'),'Bootleg','1990'),e('live',rg('g1',s=['Live']),dt='1991'),e('single',rg('g2','Single'),dt='1992'),e('album2',rg('g3'),dt='1998'),e('album',rg('g3'),dt='1997')]},{'score':99,'releases':[e('film',rg('g4',s=['Soundtrack']),dt='1996')]}]}
B._demander=faux; r=[x.id for x in B.chercher('x',titre='y')]; B._demander=lambda c,stop=None,**q:{'releases':[{'id':'court','score':100,'track-count':3},{'id':'pirate','score':100,'track-count':16,'status':'Bootleg'},{'id':'long','score':58,'track-count':16},{'id':'autre','score':30,'track-count':16}]}; r2=[x.id for x in B.chercher('',album='y',nombre=16)]; ok('classement par album',r2==['long','court','pirate','autre'],r2); B._demander=d_; ok('classement par titre',r==['album','film','single','live','pirate'],r)
y=[mk('/a/padam.mp3',titre='Padam, Padam...'),mk('/a/02 - x.mp3'),mk('/a/z.mp3',titre='Autre chose')]; [setattr(m,'duree',d_) for m,d_ in zip(y,(1,1,50))]; ok('association',B.associer(y,d.pistes)=={'/a/padam.mp3':2,'/a/02 - x.mp3':1},B.associer(y,d.pistes)); ok('tags',B.tags(d,d.pistes[0])=={'titre':'La Foule','artiste':'Édith Piaf','album':'Été 83','artiste_album':'Édith Piaf','annee':'1983','piste':'1','total':'3','genre':'Chanson','editeur':'Pathé'},B.tags(d,d.pistes[0]))
# --- fenetres
app=QApplication([]); app.setStyle('Fusion'); pf=app.font(); pf.setPointSizeF(10.5); app.setFont(pf); demandes=[]
OUT=os.path.expanduser('~/w/shots')
def shot(o,n): QTest.qWait(150); o.grab().save(f'{OUT}/{n}.png')
def conf(*a): demandes.append(a[2]); return True
for x,t in (('01 - mp3.mp3','La Foule'),('02 - m4a.m4a','MILORD (Official Video)'),('03 - flac.flac','')): os.path.exists(Z+'/'+x) or print('absent',x)
for m in M.chercher(R): m.tags.update(album='ete 83' if m.nom[:2] in ('01','02','03') else 'Autre',artiste='Édith Piaf' if m.nom[1] in '13' else 'EDITH PIAF',titre={'1':'La Foule','2':'MILORD (Official Video)','3':'Padam padam'}.get(m.nom[1],'Titre '+m.nom[1])); m.image=I1 if m.nom[1]=='4' else None; M.appliquer([m])
av=et(); d=F.Musique(R,True,conf); d.show(); d.chercher(); d.m.sort(key=lambda m:m.nom); d.remplir(); QTest.qWait(100); ok('sept lignes',d.table.rowCount()==7); ok('largeur',d.width()<=1300 and d.height()<=740,(d.width(),d.height()))
c=d.fiche.champs; d.table.selectRow(0); ok('fiche',c['titre'].text()=='La Foule' and c['compilation'].checkState()==0 and not d.fiche.b_retirer.isEnabled()); c['compositeur'].setFocus(); QTest.keyClicks(c['compositeur'],'Cabral'); QTest.keyClick(c['compositeur'],Qt.Key_Return); ok('compositeur',d.m[0].tags['compositeur']=='Cabral' and '(1)' in d.go.text(),d.go.text()); c['paroles'].setPlainText('Je revois\nla ville'); ok('paroles',d.m[0].tags['paroles']=='Je revois\nla ville')
d.table.selectAll(); ok('plusieurs',c['titre'].text()=='' and c['titre'].placeholderText()==F.PLUSIEURS and '7' in d.fiche.titre.text()); c['titre'].setFocus(); QTest.keyClick(c['titre'],Qt.Key_Tab); ok('titres saufs',len({m.tags['titre'] for m in d.m})==7); QTest.keyClicks(c['titre'],'z'); QTest.keyClick(c['titre'],Qt.Key_Backspace); QTest.keyClick(c['titre'],Qt.Key_Return); ok('vide sans effet',len({m.tags['titre'] for m in d.m})==7)
c['tempo'].setText('99'); c['tempo'].setModified(True); c['tempo'].editingFinished.emit(); c['compilation'].click(); ok('pour tous',all(m.tags['tempo']=='99' and m.tags['compilation']=='1' for m in d.m)); d.fiche.poser_image(I2); shot(d,'m_fiche'); ok('image pour tous',all(m.image==I2 for m in d.m) and d.table.item(0,8).text()=='oui'); c['tempo'].vider.trigger(); ok('vider',not any(m.tags['tempo'] for m in d.m)); d.b_oublier.click(); ok('oublier',not any(m.modifie() for m in d.m) and not d.go.isEnabled() and d.fiche.champs['compositeur'].text()=='')
d.table.clearSelection()
def pendant(f,b):
    vus=[]
    def g():
        x=app.activeModalWidget()
        if x is None or x is d or isinstance(x,QProgressDialog): return QTimer.singleShot(50,g)
        vus.append(x.windowTitle())
        try: f(x)
        except Exception as e: ex.append(repr(e)); x.reject()
    QTimer.singleShot(50,g); b.click(); return vus
def g(x):
    ok('propre',x.arbre.topLevelItemCount()==1,x.info.text()); x.casse.setCurrentIndex(1); shot(x,'m_nettoyer'); ok('majuscules et mentions',x.valeurs.get(d.m[1].chemin,{}).get('titre')=='Milord' and x.valeurs[d.m[1].chemin].get('artiste')=='Edith Piaf',x.valeurs); x.avant.setText('foule'); x.apres.setText('Fête'); x.go.click(); ok('attend apercu',x.isVisible()); x.go.click()
pendant(g,d.b_nettoyer); ok('nettoye',d.m[0].tags['titre']=='La Fête' and d.m[1].tags['titre']=='Milord',d.m[0].tags['titre']); d.b_oublier.click()
def g(x): shot(x,'m_controler'); ok('constats',x.arbre.topLevelItemCount()>=3 and len(x.lignes)>=2,x.info.text()); ok('artiste unifie',any(r.get('artiste')=='Édith Piaf' for r in x.valeurs.values()),x.valeurs); x.go.click()
pendant(g,d.b_controler); ok('controle repris',{m.tags['artiste'] for m in d.m}=={'Édith Piaf'} and all(m.image==I1 or m.pochette for m in d.m if m.tags['album']=='Autre'),[(m.nom,m.tags['artiste'],m.image is None) for m in d.m]); d.b_oublier.click()
def g(x):
    ok('groupes',x.album.count()==2 and not VU[n0:],[x.album.itemText(i) for i in range(x.album.count())]); x.confirmer=conf; x.b_chercher.click(); ok('accord demande','musicbrainz.org' in demandes[-1]); ok('choix',x.trouves.topLevelItemCount()==2 and len(x.lignes)==3 and [z.currentData() for _,_,z in x.lignes]==[0,1,2],x.info.text()); ok('sans ecraser',all('titre' not in x.proposes(m,i.currentData()) for m,_,i in x.lignes)); x.ecraser.setChecked(True); shot(x,'m_internet'); x.go.click(); ok('suivant',x.album.currentIndex()==1 and x.album.itemText(0).startswith('✓') and not x.go.isEnabled()); V.shutdown(); V.server_close(); x.b_chercher.click(); ok('panne expliquee','ne répond pas' in x.info.text(),x.info.text()); x.reject()
n0=len(VU); pendant(g,d.b_internet); L={m.nom[1]:m for m in d.m}; ok('internet repris',L['2'].tags['titre']=='Milord' and L['2'].tags['annee']=='1983' and L['2'].image and '(3)' in d.go.text(),d.go.text()); ok('rien ecrit avant',et()==av); ok('envoi minimal',all('mp3' not in str(v[2]) and R not in str(v) for v in VU))
QTest.qWait(50); d.go.click(); ok('enregistre',all(M.lire(L[i].chemin).tags['album']=='Été 83' and M.pochette(L[i].chemin) for i in '123') and not d.go.isEnabled(),d.info.text()); shot(d,'m_fin'); d.reject(); core.annuler(core.dernier_journal()); ok('annule',et()==av)
ok('exceptions',not ex,ex); shutil.rmtree(T); print(N[0],'reussis,',N[1],'echecs')
