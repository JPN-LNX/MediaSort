# 3.1 : lire les documents scannés et les photos de papiers (textes inventés)
import os, sys, tempfile, subprocess
_t=tempfile.mkdtemp(prefix='h',dir=os.path.expanduser('~/w'))
if 'MS' not in os.environ: os.environ['MS']=os.path.expanduser('~/w/src')
exec(open(__file__.replace('test_31','test_ui')).read().split("app=QApplication")[0])
from PIL import Image,ImageDraw,ImageFont,ImageFilter,ImageChops
from mediasort import lecture as L, documents as D, fdocuments as FD
def shot(o,n): QTest.qWait(150); o.grab().save(f'{OUT}/{n}.png')
app=QApplication([]); app.setStyle('Fusion'); pf=app.font(); pf.setPointSizeF(10.5); app.setFont(pf)
F=ImageFont.truetype(subprocess.run(['fc-match','-f','%{file}','sans'],stdout=subprocess.PIPE).stdout.decode(),34)
TX={'Factures':'EDF Service client\nFacture n° 12345 du 12 mars 2024\nRéférence client 0088 451\nConsommation du mois de février\nTotal HT 54,20\nMontant TTC 65,04\nMerci de votre confiance','Santé':'Docteur Anne Exemple\nMédecin généraliste\nOrdonnance\nParacétamol, un comprimé trois fois par jour\nTraitement pendant cinq jours\nSignature du médecin','Impôts':'Direction générale des finances publiques\nAvis d’impôt sur les revenus\nNuméro fiscal du déclarant\nRevenu fiscal de référence\nNombre de parts et foyer fiscal'}
def page(t):
    g=Image.new('L',(1240,1754),245); q=ImageDraw.Draw(g); [q.text((110,130+i*85),l,30,F) for i,l in enumerate(t.split('\n'))]; return g
def photo(t,a,fond=(120,85,60)):
    m=Image.new('RGB',(2400,3200),fond); p=page(t).resize((1900,2690)).convert('RGB').rotate(a,expand=True,fillcolor=fond); p=p.resize((min(p.width,2300),min(p.height,3100))); m.paste(p,(80,60)); g=Image.linear_gradient('L').rotate(90).resize(m.size).point(lambda x:110+x*145//255); return ImageChops.multiply(m,Image.merge('RGB',[g]*3)).filter(ImageFilter.GaussianBlur(1.2))
R=T+'/scans'; os.makedirs(R+'/s')
page(TX['Factures']).save(R+'/scan1.pdf',resolution=150); page(TX['Impôts']).rotate(180).save(R+'/s/envers.pdf',resolution=150); page('').save(R+'/vide.pdf',resolution=150); page('Tarte aux pommes de grand-mère\nPréparer la farine, le beurre, le sucre\nMélanger doucement les oeufs avec le lait\nCuire pendant trente minutes').save(R+'/recette.pdf',resolution=150); page('').save(R+'/facture gaz.pdf',resolution=150)
photo(TX['Santé'],2).save(R+'/IMG_1.jpg',quality=80); photo(TX['Factures'],90).save(R+'/s/IMG_2.jpg',quality=80); x=photo(TX['Impôts'],0).transpose(Image.ROTATE_90); e=Image.Exif(); e[274]=6; x.save(R+'/IMG_3.jpg',quality=80,exif=e)
Image.effect_noise((1600,1200),60).convert('RGB').save(R+'/facture.jpg',quality=60); Image.merge('RGB',[Image.linear_gradient('L').resize((1600,1200))]*3).save(R+'/ciel.jpg',quality=95); photo(TX['Factures'],0).save(R+'/Screenshot_20240101-101010.jpg',quality=80); open(R+'/casse.jpg','wb').write(b'\xff\xd8'+b'x'*30000); open(R+'/casse.pdf','wb').write(b'%PDF-1.4 rien')
def et(): return {os.path.relpath(os.path.join(a,n),R):(open(os.path.join(a,n),'rb').read(),os.stat(os.path.join(a,n)).st_mtime_ns) for a,_,ns in os.walk(R) for n in ns}
av=et(); C=lambda l:{os.path.relpath(c.fichier.chemin,R):(c.categorie,c.certitude,c.lu) for c in l}
ok('pret',L.disponible()=='',L.disponible()); tmp=set(os.listdir(tempfile.gettempdir())); t=time.time(); l=C(D.chercher(R,R+'/x')[0]); t1=time.time()-t; print('pdf',round(t1,1))
ok('pdf scannes',l=={'scan1.pdf':('Factures',D.SUR,True),'s/envers.pdf':('Impôts',D.SUR,True),'vide.pdf':('','',True),'recette.pdf':('','',True),'facture gaz.pdf':('Factures',D.SUR,True),'casse.pdf':('','',True)},l)
t=time.time(); l2=C(D.chercher(R,R+'/x')[0]); t2=time.time()-t; ok('memoire',l2==l and t2<t1/2,(t1,t2))
t=time.time(); p=C(D.chercher(R,R+'/x',photos=True)[0]); print('photos',round(time.time()-t,1)); im={k:v for k,v in p.items() if k.endswith('.jpg')}
ok('photos de papiers, jamais sures',im=={'IMG_1.jpg':('Santé',D.DOUTE,True),'s/IMG_2.jpg':('Factures',D.DOUTE,True),'IMG_3.jpg':('Impôts',D.DOUTE,True)},im)
m=open(core.DONNEES+'/lecture.json',encoding='utf-8').read(); ok('texte lu jamais garde','aracétamol' not in m and 'aracetamol' not in m and '12345' not in m and 'Exemple' not in m); ok('lecture seule',et()==av); reste={x for x in set(os.listdir(tempfile.gettempdir()))-tmp if x.startswith('mediasort-')}; ok('rien laisse dans tmp',not reste,reste)
for a in (-11,8,97): photo(TX['Factures'],a).save(T+'/p.jpg',quality=80); r=D.classer('p',L.lire(T+'/p.jpg')); ok(f'papier penche {a}',r[0]=='Factures',r)
# arrêt : rien de faux en mémoire
os.remove(core.DONNEES+'/lecture.json'); c=[0]
def stop(): c[0]+=1; return c[0]>24
D.chercher(R,R+'/x',True,None,stop,True); ok('arret puis reprise',C(D.chercher(R,R+'/x',photos=True)[0])==p)
open(core.DONNEES+'/lecture.json','w').write('{"cle":3'); ok('memoire abimee',C(D.chercher(R,R+'/x')[0])==l)
# sans Tesseract
w0=L.shutil.which; L.shutil.which=lambda x:None if x=='tesseract' else w0(x); ok('sans tesseract','apt install' in L.disponible() and C(D.chercher(R,R+'/x',photos=True)[0])['scan1.pdf']==('','',False)); d=FD.Documents(R,True,ui.Apercu,lambda *a:True); ok('case grisee',not d.photos.isEnabled()); d.deleteLater(); L.shutil.which=w0
# fenêtre
d=FD.Documents(R,True,ui.Apercu,lambda *a:True); d.show(); d.chercher(); n=len(d.coche); ok('pdf coches',n==3 and not d.photos.isChecked(),n); d.photos.click(); ok('photos non cochees',len(d.coche)==3 and '3 à vérifier' in d.info.text(),d.info.text()); shot(d,'x_documents')
y=next(y for y in d.lignes() if y.text(0)=='IMG_1.jpg'); y.setCheckState(0,Qt.Checked); d.go.click(); ap=et(); ok('ranges',{k for k in ap if k.startswith(D.NOM)}=={D.NOM+'/'+x for x in ('Factures/scan1.pdf','Factures/facture gaz.pdf','Impôts/envers.pdf','Santé/IMG_1.jpg')} and 's/IMG_2.jpg' in ap and sorted(ap.values())==sorted(av.values()),list(ap)); core.annuler(core.dernier_journal()); ok('annule',et()==av)
ok('exceptions',not ex,ex); shutil.rmtree(T); shutil.rmtree(_t); print(N[0],'reussis,',N[1],'echecs')
