import os, sys, tempfile, shutil, time, datetime as dt, subprocess
T=tempfile.mkdtemp(prefix='ui',dir=os.path.expanduser('~/w')); os.environ.update(XDG_DATA_HOME=T+'/data',XDG_CONFIG_HOME=T+'/cfg')
sys.path.insert(0, os.environ.get('MS', os.path.expanduser('~/w/src')))
from PIL import Image
from PyQt5.QtWidgets import *
from PyQt5.QtCore import *
from PyQt5.QtTest import QTest
from mediasort import ui, outils, core, doublons, carte
OUT=os.path.expanduser('~/w/shots'); os.makedirs(OUT,exist_ok=True)
N=[0,0]
def ok(n,c,i=''):
    N[0 if c else 1]+=1
    if not c: print('ECHEC',n,i)
ex=[]; sys.excepthook=lambda *a:(ex.append(a),sys.__excepthook__(*a))
R=T+'/Famille'; os.makedirs(R+'/Italie août 2004'); os.makedirs(R+'/Alpes février 2020'); os.makedirs(R+'/docs')
def ph(p,d,la=None,lo=None,g=0):
    im=Image.new('RGB',(800,600),(90+g*8%120,140,190)); im.paste((60,110,70),(0,380,800,600)); im.paste((240,220,120),(600-g*30%400,60,680-g*30%400,140)); im.save(p)
    a=['exiftool','-q','-q','-overwrite_original',f'-DateTimeOriginal={d}',f'-CreateDate={d}']
    if la is not None: a+=[f'-GPSLatitude={abs(la)}','-GPSLatitudeRef='+'NS'[la<0],f'-GPSLongitude={abs(lo)}','-GPSLongitudeRef='+'EW'[lo<0]]
    subprocess.run(a+[p],check=True)
for i in range(6): ph(f'{R}/Italie août 2004/P10{i:02}.jpg',f'2004:01:0{i+1} 10:00:00',45.464+i*.002,9.19,i)
ph(R+'/Italie août 2004/P1010.jpg','2004:01:08 10:00:00',45.437,12.33,7)
for i in range(4): ph(f'{R}/Alpes février 2020/IMG_{i}.jpg',f'2020:02:1{i} 11:00:00',45.92+i*.01,6.87,i+8)
ph(R+'/x.jpg','2019:07:14 10:00:00',48.858,2.294,3)
open(R+'/docs/contrat.txt','w').write('Contrat de location\nEntre les soussignés\n'); shutil.copy(R+'/docs/contrat.txt',R+'/docs/contrat (1).txt')
open(R+'/docs/m.pdf','wb').write(b'%PDF-1.4'+b'x'*200000+b'%%EOF'); shutil.copy(R+'/docs/m.pdf',R+'/facture.pdf'); open(R+'/docs/lib.so','wb').write(b'e'*500); shutil.copy(R+'/docs/lib.so',R+'/lib.so')
app=QApplication([]); app.setStyle('Fusion')
w=ui.Fenetre(R); w.show()
def att(c,s=30):
    t=time.time()
    while not c() and time.time()-t<s: QTest.qWait(30)
    return c()
def shot(o,n): QTest.qWait(150); o.grab().save(f'{OUT}/{n}.png')
w.lancer('parcourir'); att(lambda:w.frais); ok('liste',len(w.modele.l)==18,len(w.modele.l))
ui.confirmer=lambda *a:True; msgs=[]; ui.Fenetre.bilan=lambda s,t,e:msgs.append((t,e))
def modal(f,g):
    def h():
        d=app.activeModalWidget()
        if d is None: return QTimer.singleShot(100,h)
        try: g(d)
        except Exception as e: ex.append(e); print('ECHEC',repr(e))
        finally:
            if d.isVisible(): d.reject()
    QTimer.singleShot(200,h); f()
# Milan
w.table.clearSelection()
for r in range(w.filtre.rowCount()):
    if 'Italie' in w.ligne(w.filtre.index(r,0)).chemin: w.table.selectionModel().select(w.filtre.index(r,0),QItemSelectionModel.Select|QItemSelectionModel.Rows)
def g(d): d.edit.setDateTime(QDateTime(2004,8,15,10,0,0)); d.accept()
modal(w.corriger_date,g); ok('retenue',sum(f.retenue.d.month==8 for f in w.selection())==7)
shot(w,'1_principal')
def g(d): shot(d,'2_dates'); ok('lot 7',len(d.lot)==7,len(d.lot)); d.go.click()
modal(w.ecrire_dates,g); ok('ecrit',msgs and msgs[-1][0].startswith('7 date') and not msgs[-1][1],msgs)
def g(d): d.portee.setCurrentIndex(d.portee.findData(1)); shot(d,'3_ranger'); ok('plan',sum(e.etat=='deplacer' for e in d.plan)==12,len(d.plan)); d.vider.setChecked(True); d.go.click()
modal(w.ranger,g); att(lambda:w.frais); ok('range',os.path.exists(R+'/2004/2004-08 Italie/P1000.jpg'),msgs[-1]); ok('liste apres',len(w.modele.l)==18)
def g(d):
    shot(d,'4_carte'); v=d.vue; ok('groupes',2<=len(v.groupes)<=5,len(v.groupes)); g0=max(v.groupes,key=lambda x:len(x[2])); p=v.ecran(*g0[:2]); QTest.mouseClick(v,Qt.LeftButton,pos=QPoint(int(p[0]),int(p[1]))); ok('clic',d.choisies==g0[2])
    v.cx,v.cy=carte.projeter(45.92,6.87); v.ech=60000; v.borner(); shot(d,'5_carte_zoom'); t=time.time(); v.grab(); print('dessin carte %.2f s'%(time.time()-t)); d.nb=len(d.choisies); w.nb=d.nb; d.accept()
modal(w.carte,g); ok('filtre carte',w.filtre.rowCount()==w.nb,w.filtre.rowCount()); w.choix.setCurrentIndex(0)
w.cherche.setText('italie'); ok('recherche lieu',w.filtre.rowCount()>=7); w.cherche.clear()
def g(d):
    att(lambda:not d.fil); ok('3 groupes',len(d.groupes())==3,len(d.groupes())); d.tout(True); c=[os.path.basename(x.data(0,Qt.UserRole)) for x in d.coches()]; ok('autres jamais coches',len(c)==2 and not any(x.endswith('.so') for x in c),c)
    x=d.enfants(d.groupes()[1])[0]; d.arbre.setCurrentItem(x); shot(d,'6_doublons'); d.genre.setCurrentIndex(d.genre.findData('Photos')); d.chercher(); att(lambda:not d.fil); ok('filtre type',len(d.groupes())==0)
modal(w.chercher_doublons,g)
S=T+'/sauv'; shutil.copytree(R,S); os.remove(S+'/2019/2019-07/x.jpg')
def g(d): d.b.setText(S); d.go.click(); shot(d,'7_sauvegarde'); ok('sauv','1 absent' in d.info.text(),d.info.text())
modal(w.sauvegarde,g)
t=open(R+'/2019/2019-07/x.jpg','rb').read(); open(R+'/coupe.jpg','wb').write(t[:len(t)//2])
def g(d): d.go.click(); d.arbre.setCurrentItem(d.arbre.topLevelItem(0)); shot(d,'8_abimes'); ok('abime',d.arbre.topLevelItemCount()==1,d.info.text())
modal(w.abimes,g)
w.ecrire_csv(T+'/l.csv'); ok('csv','Milan' in open(T+'/l.csv',encoding='utf-8-sig').read())
w.annuler(); att(lambda:not w.fil); ok('annule rangement',os.path.exists(R+'/Italie août 2004/P1000.jpg') and not msgs[-1][1],msgs[-1])
w.annuler(); att(lambda:not w.fil); f=next(f for f in w.modele.l if f.nom=='P1000.jpg'); ok('annule dates',f.prise==dt.datetime(2004,1,1,10),f.prise)
ok('aucune exception',not ex,ex); w.close(); shutil.rmtree(T); print(N[0],'reussis,',N[1],'echecs')
