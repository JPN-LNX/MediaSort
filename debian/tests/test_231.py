src=open(__file__.replace('test_231','test_23')).read()
exec(src.split("f('IMG_20160521_144210.jpg')")[0].replace("__file__.replace('test_23',","__file__.replace('test_231',"))
J=lambda *a:dt.datetime(*a)
for n,d in {'FB_IMG_1465412345678.jpg':dt.datetime.fromtimestamp(1465412345),'190714_153012.jpg':J(2019,7,14,15,30,12),'14072019.jpg':J(2019,7,14),'2019-7-4.jpg':J(2019,7,4),'14 juil. 2019.jpg':J(2019,7,14),'Jul 14, 2019.jpg':J(2019,7,14),'3 févr 2018 b.jpg':J(2018,2,3),'IMG_20160521_144210.jpg':J(2016,5,21,14,42,10),'2019 (12).jpg':J(2019,1,1),'IMG_1234.jpg':None,'mms_img1681588277.jpg':None,'991231_101010.jpg':None,'9999999999999.jpg':None,'31022019.jpg':None,'marché 12 2019 5.jpg':J(2019,1,1)}.items():
    r=core.date_large(n); ok('large '+n,(r.d if r else None)==d,r)
f('FB_IMG_1465412345678.jpg'); f('14 juil. 2019.jpg'); f('juin 2014.jpg'); f('Gateau.jpg'); f('190714_153012.jpg','2015:03:03 12:00:00'); f('IMG_20190101_120000.jpg','2019:01:01 12:00:00')
et=lambda:{os.path.join(a,n):(hashlib.sha256(open(os.path.join(a,n),'rb').read()).hexdigest(),os.stat(os.path.join(a,n)).st_mtime_ns) for a,_,ns in os.walk(R) for n in ns}
av=et(); L={x.nom:x for x in core.analyser(R)}; g=lambda n:P.proposer(L[n])
ok('facebook propose',g('FB_IMG_1465412345678.jpg').cochee); ok('abrege propose',bool(g('14 juil. 2019.jpg'))); ok('mois non propose',g('juin 2014.jpg') is None); ok('pas de faux conflit',not L['190714_153012.jpg'].anomalies.get('NOM') and g('190714_153012.jpg') is None)
a=src.index("app=QApplication"); b=src.index("clic(B['dates'])"); exec(src[a:b].replace("__file__.replace('test_23',","__file__.replace('test_231',"))
clic(B['dates']); att(lambda:w.mode=='dates' and not w.fil); ok('bouton visible',w.b_nom.isVisible())
modal(lambda:clic(w.b_nom),lambda d:ok('demande une selection','Sélectionnez' in d.text()))
w.choix.setCurrentIndex(0) if w.choix.itemText(0).startswith('Tou') else None; QTest.qWait(200); w.table.selectAll(); print(len(w.selection()))
modal(lambda:clic(w.b_nom),lambda c:(shot(c,'q_nom'),print([(x.text(0),x.text(2),x.text(3)) for _,x,_ in c.lignes]),ok('quatre',len(c.retenues())==4,len(c.retenues())),c.go.click())); shot(w,'q_dates')
ok('sans erreur',msgs and not msgs[-1][1],msgs); N2={x.nom:x.prise for x in core.analyser(R)}
ok('ecrit',N2=={'FB_IMG_1465412345678.jpg':dt.datetime.fromtimestamp(1465412345),'14 juil. 2019.jpg':J(2019,7,14,12),'juin 2014.jpg':J(2014,6,1,12),'Gateau.jpg':None,'190714_153012.jpg':J(2019,7,14,15,30,12),'IMG_20190101_120000.jpg':J(2019,1,1,12)},N2)
w.annuler(); QTest.qWait(400); att(lambda:not w.fil); ok('retour exact',et()==av)
ok('exceptions',not ex,ex); w.close(); shutil.rmtree(T); print(N[0],'reussis,',N[1],'echecs')
