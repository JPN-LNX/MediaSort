exec(open(__file__.replace('test_234','test_ui')).read().split("for i in range(6): ph(")[0])
L=R+'/Photos de vacances avec un nom vraiment très long pour vérifier/Sous-dossier été 2019/Troisième niveau'; os.makedirs(L)
app=QApplication([]); app.setStyle('Fusion'); pf=app.font(); pf.setPointSizeF(10.5); app.setFont(pf)
vus=[]; ui.QFileDialog.getExistingDirectory=staticmethod(lambda *a,**k:(vus.append(1),L)[1])
w=ui.Fenetre(R); w.resize(1200,700); w.show(); QTest.qWait(300); a=w.accueil
ok('taille',a.changer.height()>=62 and a.bilan.height()==a.changer.height() and abs(a.changer.width()-a.bilan.width())<=1,(a.changer.size(),a.bilan.size())); ok('sans defilement',a.verticalScrollBar().maximum()==0,a.verticalScrollBar().maximum())
w.grab().save(OUT+'/r_accueil.png'); QTest.mouseClick(a.changer,Qt.LeftButton,pos=QPoint(200,60)); QTest.qWait(300); ok('choix',len(vus)==1 and w.racine==L,w.racine); w.grab().save(OUT+'/r_long.png'); ok('chemin court','…' in a.chemin.text() and a.changer.toolTip()==L and a.verticalScrollBar().maximum()==0,a.chemin.text()); ok('largeur',w.minimumSizeHint().width()<=1100 and a.horizontalScrollBar().maximum()==0,(w.minimumSizeHint().width(),a.horizontalScrollBar().maximum()))
ok('exceptions',not ex,ex); w.close(); shutil.rmtree(T); print(N[0],'reussis,',N[1],'echecs')
