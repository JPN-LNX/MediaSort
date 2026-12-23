exec(open(__file__.replace('test_23','test_ui')).read().split("for i in range(6): ph(")[0])
import hashlib
from mediasort import propositions as P
D=R+'/c'; os.makedirs(D)
def f(n,d=None,c=None,m=None,dos='c'):
    os.makedirs(f'{R}/{dos}',exist_ok=True); p=f'{R}/{dos}/{n}'; ph(p,d or '2001:01:01 00:00:00')
    if not d: subprocess.run(['exiftool','-q','-all=','-overwrite_original',p])
    if c: subprocess.run(['exiftool','-q','-overwrite_original','-CreateDate='+c,p])
    t=dt.datetime.strptime(m or d or '2024:01:01 00:00:00','%Y:%m:%d %H:%M:%S').timestamp(); os.utime(p,(t,t))
f('IMG_20160521_144210.jpg'); f('Noël 25-12-2015.jpg'); f('vacances 2014.jpg'); f('Gateau.jpg')
f('IMG_20160103_214446.jpg','2016:01:02 09:31:19','2002:12:08 12:00:00')       # Kazam, nom trompeur
f('IMG_20160109_101010.jpg','2016:01:05 16:42:17'); f('IMG_20160105_101010.jpg','2016:01:05 10:10:10')
f('IMG_20170510_120000.jpg','2017:05:01 12:00:00',m='2017:05:10 12:00:00')      # le fichier confirme le nom
f('PXL_20210601_221500123.jpg','2021:06:02 00:15:00')                           # heure universelle
f('IMG_20180701_120000.jpg','2002:12:08 12:00:00'); f('IMG_20180702_120000.jpg','2010:01:01 00:04:00')
f('IMG_20190101_120000.jpg','2015:03:03 12:00:00'); f('IMG_1.jpg','2016:01:05 16:42:17','2002:12:08 12:00:00')
f('IMG_2.jpg','2016:01:05 16:42:17',m='2010:01:05 16:42:17'); f('IMG_3.jpg','2016:01:05 16:42:17',m='2019:08:09 10:00:00')
f('IMG_20200212_110000.jpg','2004:06:01 11:00:00',dos='Alpes février 2020')
f('IMG_20170102_120000.jpg','1970:01:01 00:00:00'); f('IMG_20160109_090000 (été).jpg','2016:01:05 09:00:00')
et=lambda:{os.path.join(a,n):(hashlib.sha256(open(os.path.join(a,n),'rb').read()).hexdigest(),os.stat(os.path.join(a,n)).st_mtime_ns) for a,_,ns in os.walk(R) for n in ns}
av=et(); L=core.analyser(R); core.voisinage(L); Q={x.nom:P.proposer(x) for x in L}
def v(n,g,c,co):
    q=Q[n]; ok(n,(q is None and g is None) or (q and (q.groupe,q.choix,q.cochee)==(g,c,co)),q and (q.groupe,q.choix,q.cochee,list(q.fichier.anomalies)))
v('IMG_20160521_144210.jpg',P.SANS,['nom'],True); v('Noël 25-12-2015.jpg',P.SANS,['nom'],True); v('vacances 2014.jpg',None,0,0); v('Gateau.jpg',None,0,0)
v('IMG_20160103_214446.jpg',P.CONFLIT,['prise','nom'],True); v('IMG_20170510_120000.jpg',P.DOUTE,['prise','nom'],False); v('PXL_20210601_221500123.jpg',None,0,0)
for n in ('IMG_20180701_120000.jpg','IMG_20180702_120000.jpg','IMG_20200212_110000.jpg'): v(n,P.FAUSSE,['nom','prise'],True)
v('IMG_20170102_120000.jpg',P.FAUSSE,['nom'],True) if Q['IMG_20170102_120000.jpg'].fichier.prise else v('IMG_20170102_120000.jpg',P.SANS,['nom'],True)
v('IMG_20190101_120000.jpg',P.DOUTE,['prise','nom'],False); v('IMG_1.jpg',P.SECONDE,['prise'],True); v('IMG_2.jpg',P.FICHIER,['prise'],True); v('IMG_3.jpg',P.COPIE,['prise'],False); v('IMG_20160105_101010.jpg',None,0,0)
d=dt.datetime(2016,1,2,9,31,19)
for a,b in (('IMG_20160103_214446.JPG','IMG_20160102_093119.JPG'),('a 03-01-2016 b.jpg','a 02-01-2016 b.jpg'),('2016-01-03 à 21.44.46 é.jpg','2016-01-02 à 09.31.19 é.jpg'),('PXL_20160103_214446123.jpg','PXL_20160102_093119123.jpg'),('le 3 janvier 2016.jpg','le 2016-01-02.jpg'),('20160103-WA0001.jpg','20160102-WA0001.jpg')): ok('nom '+a,core.remplacer_date(a,d)==b,core.remplacer_date(a,d))
app=QApplication([]); app.setStyle('Fusion'); pf=app.font(); pf.setPointSizeF(10.5); app.setFont(pf)
ui.confirmer=lambda *a:True; msgs=[]; ui.Fenetre.bilan=lambda s,t,e:msgs.append((t,e)); w=ui.Fenetre(R); w.show()
exec('def att'+open(__file__.replace('test_23','test_simple')).read().split('def att')[1].split("B=w.accueil")[0])
B=w.accueil.boutons; clic=lambda b:QTest.mouseClick(b,Qt.LeftButton)
clic(B['dates']); att(lambda:w.mode=='dates' and not w.fil); ok('compteur','(13)' in w.b_prop.text(),w.b_prop.text()); shot(w,'p_dates')
def g(c):
    shot(c,'p_corrections'); ok('nombre',len(c.retenues())==11,len(c.retenues()))
    q,x,k=[l for l in c.lignes if l[0].fichier.nom=='IMG_20190101_120000.jpg'][0]; x.setCheckState(0,Qt.Checked); k.setCurrentIndex(1); ok('description suit',x.text(3).startswith('Date dans la photo'),x.text(3)); c.go.click()
modal(lambda:clic(w.b_prop),g); print(msgs); ok('sans erreur',msgs and not msgs[-1][1],msgs)
N2={x.nom:x for x in core.analyser(R)}
ok('kazam',N2['IMG_20160102_093119.jpg'].secondaire==d); ok('nom inscrit',N2['IMG_20160521_144210.jpg'].prise==dt.datetime(2016,5,21,14,42,10)); ok('midi',N2['Noël 25-12-2015.jpg'].prise==dt.datetime(2015,12,25,12)); ok('choix nom',N2['IMG_20190101_120000.jpg'].prise==dt.datetime(2019,1,1,12)); ok('faux 2002',N2['IMG_20180701_120000.jpg'].prise.year==2018); ok('parenthese','IMG_20160105_090000 (été).jpg' in N2); ok('doute intact','IMG_20170510_120000.jpg' in N2); ok('fichier',N2['IMG_2.jpg'].modif==N2['IMG_2.jpg'].prise); ok('copie intacte',N2['IMG_3.jpg'].modif.year==2019)
ok('reste',w.b_prop.text().endswith('(1)…'),w.b_prop.text())
ok('un seul journal',len(os.listdir(core.DOSSIER_JOURNAUX))==1); clic(w.b_annuler) if w.b_annuler.isVisible() else w.annuler(); QTest.qWait(500); att(lambda:not w.fil); ok('retour exact',et()==av)
ok('exceptions',not ex,ex); w.close(); shutil.rmtree(T); print(N[0],'reussis,',N[1],'echecs')
