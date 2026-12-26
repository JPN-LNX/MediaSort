# 2.9 : ranger les documents, tri rapide
import os, sys, tempfile, zipfile, subprocess
_t=tempfile.mkdtemp(prefix='h',dir=os.path.expanduser('~/w'))
if 'MS' not in os.environ: os.environ['MS']=os.path.expanduser('~/w/src')
exec(open(__file__.replace('test_29','test_ui')).read().split("app=QApplication")[0])
from mediasort import documents as D, fdocuments as FD, tri as TR, doublons
from PyQt5.QtGui import QPdfWriter, QPainter, QImage, QColor
from PyQt5.QtCore import QPoint
def shot(o,n): QTest.qWait(150); o.grab().save(f'{OUT}/{n}.png')
app=QApplication([]); app.setStyle('Fusion'); pf=app.font(); pf.setPointSizeF(10.5); app.setFont(pf)
# --- noms seuls
NOMS={'FactureEDF_2024-03.pdf':'Factures','releve_de_compte_0324.pdf':'Banque','RIB.pdf':'Banque','avis_imposition_2023.pdf':'Impôts','Avis d\'impôt 2024 sur les revenus.pdf':'Impôts','TaxeFonciere2023.pdf':'Impôts','ordonnance dr Martin.pdf':'Santé','attestation_assurance_habitation.pdf':'Assurances','BulletinDePaie_Janvier.pdf':'Travail','CV_2024.docx':'Travail','quittance loyer mars.pdf':'Logement','controle technique clio.pdf':'Voiture','certificat_de_scolarite.pdf':'École et études','carte_identite_recto.pdf':'Famille et identité','boarding-pass.pdf':'Voyages','Notice d’utilisation four.pdf':'Modes d’emploi','scan0012.pdf':'','roman chapitre 3.odt':'','liste courses.txt':'','ribambelle.pdf':'','bailleul photos.txt':''}
for n,c in NOMS.items(): r=D.classer(n); ok('nom '+n,r[0]==c and (not c or r[1]==D.SUR),r)
# --- textes, nom muet
TX={'Factures':"EDF - Service client. Facture n° 12345 du 12 mars 2024. Référence client 88. Total HT 54,20 TVA 10,84 Montant TTC 65,04 €. Prélèvement sur votre compte bancaire IBAN FR76 le 28 mars.",
'Banque':"CRÉDIT AGRICOLE. RELEVÉ DE COMPTE. Compte courant n° 000. Ancien solde créditeur 1 200,00. Virement salaire 1 900. Prélèvement SEPA EDF facture. Prélèvement impôts gouv. Nouveau solde créditeur 2 400,00",
'Impôts':"DIRECTION GÉNÉRALE DES FINANCES PUBLIQUES. Avis d'impôt 2023 sur les revenus 2022. Numéro fiscal. Revenu fiscal de référence 24 000. Nombre de parts 2,5. Salaires 22 000. Prélèvement à la source",
'Santé':"Docteur Anne Dupont, médecin généraliste. Ordonnance. Paracétamol 1 g, un comprimé trois fois par jour, traitement 5 jours. ",
'Assurances':"MAIF. Attestation d'assurance responsabilité civile. Le sociétaire est assuré pour son logement et son véhicule. Contrat multirisque.",
'Travail':"BULLETIN DE PAIE. Période mars 2024. Employeur SARL X. SIRET. Salaire brut 2 300. Assurance maladie. Assurance vieillesse. Mutuelle. Net à payer avant impôt 1 800. Prélèvement à la source. Virement sur compte. Congés payés 12",
'Logement':"QUITTANCE DE LOYER. Le bailleur déclare avoir reçu du locataire la somme de 650 euros, loyer et charges de l'appartement, mars 2024.",
'Voiture':"Procès-verbal de CONTRÔLE TECHNIQUE. Véhicule Renault Clio. Immatriculation AB-123-CD. Kilométrage 123 000. Défaillances mineures. Facture jointe",
'École et études':"Collège Jean Moulin. Bulletin trimestriel, classe de 4e, élève. Moyenne générale 13,2. Conseil de classe du 12 mars. Professeur principal",
'Famille et identité':"Mairie de Lyon. EXTRAIT D'ACTE de naissance. L'officier de l'état civil. Acte de naissance n° 45",
'Voyages':"SNCF Connect. Confirmation de réservation. Votre voyage Lyon Paris. TGV INOUI 6612. Passager adulte. Montant TTC 45 €",
'Modes d’emploi':"Lave-linge X200. Manuel d'utilisation. Consignes de sécurité. Installation de l'appareil. Entretien. Dépannage. Garantie commerciale"}
for c,t in TX.items(): r=D.classer('scan01.pdf',t); ok('texte '+c,r[0]==c and r[1]==D.SUR,r)
r=D.classer('doc.pdf',"Chère Marie, nous étions en voyage la semaine dernière, le train était en retard et l'hôtel charmant."); ok('lettre jamais cochee',r[1]!=D.SUR,r); r=D.classer('doc3.txt','Bonjour docteur, voici mon examen. Le patient a repris son traitement.'); ok('indices faibles a verifier',r[:2]==('Santé',D.DOUTE),r); ok('devis',D.classer('devis toiture.pdf')[:2]==('Factures',D.SUR)); r=D.classer('recette.txt','Tarte aux pommes : 4 oeufs, farine, sucre, cuire 30 minutes'); ok('recette',r[0]=='',r); r=D.classer('Facture garage - controle technique.pdf'); print('ambigu',r); ok('mots uniques',D.classer('x','banque '*500)[0]=='')
# --- vrais formats
R=T+'/docs'; os.makedirs(R+'/vrac/anciens')
def pdf(p,t):
    w=QPdfWriter(p); w.setResolution(72); q=QPainter(w); [q.drawText(40,60+20*i,l) for i,l in enumerate(t[k:k+80] for k in range(0,len(t),80))]; q.end()
def z(p,n,x):
    with zipfile.ZipFile(p,'w',zipfile.ZIP_DEFLATED) as f: f.writestr(n,x)
pdf(R+'/vrac/scan1.pdf',TX['Banque']); z(R+'/vrac/a.docx','word/document.xml','<w:p><w:t>'+TX['Travail'].replace(' ','</w:t> <w:t>')+'</w:t></w:p>'); z(R+'/vrac/b.odt','content.xml','<t>'+TX['Logement'].replace("'",'&apos;')+'</t>'); z(R+'/c.xlsx','xl/sharedStrings.xml','<t>'+TX['Impôts']+'</t>'); open(R+'/d.txt','w',encoding='cp1252',errors='replace').write(TX['École et études']); open(R+'/e.txt','w',encoding='utf-16').write(TX['Voyages']); open(R+'/f.rtf','w').write(r"{\rtf1\ansi {\b Relev\'e9 de compte}\par Solde cr\'e9diteur}")
open(R+'/casse.pdf','wb').write(b'%PDF-1.4 n importe quoi'); open(R+'/casse.docx','wb').write(b'PK\3\4xx'); z(R+'/bombe.odt','content.xml','a'*(60<<20)); open(R+'/-q.txt','w').write('rien'); open(R+'/facture.txt','w').write('un'); open(R+'/vrac/facture.txt','w').write('deux'); open(R+'/vrac/anciens/facture 3.txt','w').write('trois'); open(R+'/photo facture.jpg','wb').write(b'x'); os.makedirs(R+'/proj/.git'); open(R+'/proj/facture.txt','w').write('p'); os.makedirs(R+'/'+D.NOM+'/Factures'); open(R+'/'+D.NOM+'/Factures/facture.txt','w').write('déjà là')
def et(): return {os.path.relpath(os.path.join(a,n),R):(open(os.path.join(a,n),'rb').read(),os.stat(os.path.join(a,n)).st_mtime_ns) for a,_,ns in os.walk(R) for n in ns}
av=et(); t0=time.time(); l,ec=D.chercher(R,R+'/'+D.NOM); print('lecture',round(time.time()-t0,2)); C={os.path.relpath(c.fichier.chemin,R):(c.categorie,c.certitude) for c in l}
ok('formats',{k:v[0] for k,v in C.items()}=={'vrac/scan1.pdf':'Banque','vrac/a.docx':'Travail','vrac/b.odt':'Logement','c.xlsx':'Impôts','d.txt':'École et études','e.txt':'Voyages','f.rtf':'Banque','casse.pdf':'','casse.docx':'','bombe.odt':'','-q.txt':'','facture.txt':'Factures','vrac/facture.txt':'Factures','vrac/anciens/facture 3.txt':'Factures'},C); ok('lecture seule',et()==av); ok('sans sous-dossiers',all('/' not in os.path.relpath(c.fichier.chemin,R) for c in D.chercher(R,R+'/'+D.NOM,False)[0]))
# --- fenêtres
ui.confirmer=lambda *a:True; msgs=[]; ui.Fenetre.bilan=lambda s,t,e:msgs.append((t,e)); w=ui.Fenetre(R); w.resize(1200,700); w.show(); QTest.qWait(200); BT=w.accueil.boutons; m=w.accueil.verticalScrollBar().maximum(); ok('accueil',len(BT)==21 and m==0,(len(BT),m)); shot(w,'v_accueil'); err=[]
def attendre(cl,f):
    def g():
        d=app.activeModalWidget()
        if not isinstance(d,cl): return QTimer.singleShot(40,g)
        try: f(d)
        except Exception as x: err.append(repr(x)); d.done(0)
    QTimer.singleShot(40,g)
def fd(d):
    ok('coches surs seulement',{d.l[i].certitude for i in d.coche}=={D.SUR} and len(d.coche)==sum(c.certitude==D.SUR for c in d.l)); shot(d,'v_documents')
    x=next(x for x in d.lignes() if x.text(0)=='casse.docx'); d.arbre.clearSelection(); d.arbre.expandAll(); x.setSelected(True); n=len(d.coche); d.reclasser('Santé'); ok('reclasser',len(d.coche)==n+1 and 'votre choix' in [y.text(1) for y in d.lignes()]); d.go.click()
attendre(FD.Documents,fd); QTest.mouseClick(BT['documents'],Qt.LeftButton); ap=et(); F=D.NOM+'/Factures/'
ok('ranges',{ap[F+x][0] for x in ('facture.txt','facture (2).txt','facture (3).txt')}=={'déjà là'.encode(),b'un',b'deux'} and ap[F+'facture.txt'][0]=='déjà là'.encode() and D.NOM+'/Santé/casse.docx' in ap and D.NOM+'/Banque/scan1.pdf' in ap and 'proj/facture.txt' in ap,list(ap)); ok('rien perdu',sorted(ap.values())==sorted(av.values())); ok('bilan',msgs and not msgs[-1][1],msgs)
w.annuler(); ok('annule',{k:v for k,v in et().items()}==av,set(et())^set(av))
# --- tri rapide
P=T+'/photos'; os.makedirs(P+'/z')
def ph(n,c): im=QImage(2400,1600,QImage.Format_RGB32); im.fill(QColor(c)); q=QPainter(im); q.setPen(QColor('white')); f=q.font(); f.setPixelSize(300); q.setFont(f); q.drawText(300,900,n); q.end(); im.save(f'{P}/{n}.jpg')
for i,c in enumerate(('#844','#484','#448','#884','#488','#848')): ph(('z/' if i>3 else '')+f'p{i}',c)
open(P+'/a_abimee.jpg','wb').write(b'xx'); open(P+'/note.txt','w').write('n'); jet=[]; bac=T+'/bac'; os.makedirs(bac)
def corb(p): jet.append(os.path.basename(p)); os.rename(p,f'{bac}/{len(jet)}')
doublons.corbeille=corb; w.choisir(P); K=lambda d,k:QTest.keyClick(d,k)
def rep(texte,puis=None):
    def g():
        m=app.activeModalWidget()
        if not isinstance(m,QMessageBox): return QTimer.singleShot(40,g)
        next(b for b in m.buttons() if texte in b.text()).click()
    QTimer.singleShot(40,g)
def t1(d):
    ok('sept photos',len(d.l)==7 and '1 / 7' in d.haut.text(),d.haut.text()); K(d,Qt.Key_Left); ok('illisible jamais jetee',d.i==0 and not d.b_jeter.isEnabled()); K(d,Qt.Key_Right); shot(d,'v_tri'); K(d,Qt.Key_Left); K(d,Qt.Key_Left); K(d,Qt.Key_Up); ok('revenir',d.i==2 and len(d.jetees())==1); K(d,Qt.Key_Right)
    from PyQt5.QtGui import QKeyEvent; from PyQt5.QtCore import QEvent
    app.sendEvent(d,QKeyEvent(QEvent.KeyPress,Qt.Key_Left,Qt.NoModifier,'',True)); ok('touche enfoncee ignoree',d.i==3)
    c=d.photo.rect().center(); QTest.mousePress(d.photo,Qt.LeftButton,Qt.NoModifier,c); QTest.mouseMove(d.photo,c-QPoint(150,0)); QTest.mouseRelease(d.photo,Qt.LeftButton,Qt.NoModifier,c-QPoint(150,0)); ok('glisser a gauche',d.i==4 and len(d.jetees())==2); QTest.mousePress(d.photo,Qt.LeftButton,Qt.NoModifier,c); QTest.mouseRelease(d.photo,Qt.LeftButton,Qt.NoModifier,c+QPoint(20,0)); ok('petit geste ignore',d.i==4)
    ok('rien jete avant la fin',not jet and 'jeter 2' in d.b_fin.text()); rep('Continuer'); d.b_fin.click(); ok('continuer',d.isVisible() and not jet); rep('Mettre'); K(d,Qt.Key_Escape); ok('corbeille a la fin',jet==['p0.jpg','p2.jpg'] and d.modifie and not d.isVisible(),jet)
attendre(TR.Tri,t1); QTest.mouseClick(BT['tri'],Qt.LeftButton)
def t2(d): ok('reprise',d.l[d.i].endswith('p3.jpg') and not d.b_debut.isHidden(),d.haut.text()); K(d,Qt.Key_Left); rep('Tout garder'); d.close(); ok('tout garder',len(jet)==2 and not d.isVisible())
attendre(TR.Tri,t2); QTest.mouseClick(BT['tri'],Qt.LeftButton)
def t3(d): ok('reprise a la photo ecartee',d.l[d.i].endswith('p3.jpg'),d.haut.text()); [K(d,Qt.Key_Right) for _ in range(3)]; ok('fini','C’est fini' in d.photo.text() and not d.b_garder.isEnabled()); K(d,Qt.Key_Right); d.b_fin.click()
attendre(TR.Tri,t3); QTest.mouseClick(BT['tri'],Qt.LeftButton)
def t4(d): ok('recommence au debut',d.i==0 and len(d.l)==5); d.b_fin.click()
attendre(TR.Tri,t4); QTest.mouseClick(BT['tri'],Qt.LeftButton); ok('photos restantes',sorted(n for _,_,ns in os.walk(P) for n in ns)==['a_abimee.jpg','note.txt','p1.jpg','p3.jpg','p4.jpg','p5.jpg'])
ok('exceptions',not ex and not err,(ex,err)); w.close(); shutil.rmtree(T); shutil.rmtree(_t); print(N[0],'reussis,',N[1],'echecs')
