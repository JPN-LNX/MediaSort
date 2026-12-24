import math
B,R,C,J,V='#24566B','#C4532D','#F4EFE4','#F2B441','#4F9A8B'
def pay(x,y,w,h,ciel,sol,sol2,soleil):
    # petite photo : ciel, soleil, deux collines
    b=y+h
    return (f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="2" fill="{ciel}"/><circle cx="{x+w*.74}" cy="{y+h*.3}" r="{h*.14}" fill="{soleil}"/>'
     f'<path d="M{x},{b-2}V{y+h*.72}L{x+w*.32},{y+h*.36}L{x+w*.72},{b}H{x+2}Q{x},{b} {x},{b-2}Z" fill="{sol}"/>'
     f'<path d="M{x+w*.42},{b}L{x+w*.7},{y+h*.58}L{x+w},{y+h*.84}V{b-2}Q{x+w},{b} {x+w-2},{b}Z" fill="{sol2}"/>')
I=[]
# 1 pile de photos
I.append(('Pile de photos','Tes photos, bien empilées',B,
 f'<g transform="rotate(-14 54 54)"><rect x="33" y="35" width="42" height="38" rx="4" fill="{J}"/></g>'
 f'<g transform="rotate(8 54 54)"><rect x="33" y="35" width="42" height="38" rx="4" fill="{R}"/></g>'
 f'<rect x="33" y="35" width="42" height="38" rx="4" fill="{C}"/>'+pay(36.5,38.5,35,31,'#BFDCE0',V,B,J)))
# 2 calendrier
I.append(('Calendrier photo','Chaque photo à sa date',J,
 f'<rect x="33" y="35" width="42" height="42" rx="5.5" fill="{C}"/><path d="M33,46.5V40.5Q33,35 38.5,35H69.5Q75,35 75,40.5V46.5Z" fill="{R}"/>'
 f'<path d="M44,31V39M64,31V39" stroke="{B}" stroke-width="4.4" stroke-linecap="round"/>'+pay(37.5,50.5,33,22,'#BFDCE0',V,B,J)))
# 3 doublons
I.append(('Double et coche','Les doublons, triés',R,
 f'<rect x="31" y="31" width="33" height="33" rx="6" fill="none" stroke="{C}" stroke-width="4.4"/>'
 f'<rect x="40.5" y="40.5" width="37" height="37" rx="7" fill="{C}" stroke="{R}" stroke-width="4"/>'
 f'<path d="M50.5,59.5L57,66L68.5,53.5" fill="none" stroke="{B}" stroke-width="5.6" stroke-linecap="round" stroke-linejoin="round"/>'))
# 4 dossier
I.append(('Dossier rangé','Les photos dans leur dossier',V,
 f'<path d="M30,41Q30,37 34,37H46L51,42H74Q78,42 78,46V70Q78,75 73,75H35Q30,75 30,70Z" fill="#C98A1E"/>'
 f'<g transform="rotate(-5 54 50)"><rect x="36" y="32" width="36" height="34" rx="3" fill="{C}"/>'+pay(39,35,30,24,'#BFDCE0',B,R,J)+'</g>'
 f'<path d="M30,56Q30,52 34,52H74Q78,52 78,56V70Q78,75 73,75H35Q30,75 30,70Z" fill="{J}"/>'))
# 5 objectif : six lames
P=lambda r,a:(54+r*math.cos(math.radians(a)),54+r*math.sin(math.radians(a)))
s=''
for k,c in enumerate([R,J,V,'#7DB3C2',B,'#8C3A5B']):
    a=60*k; p,q=P(10,a),P(10,a+60)
    # chaque lame : prolongement de deux côtés de l'hexagone jusqu'au cercle
    def bout(u,v,r=25):
        dx,dy=v[0]-u[0],v[1]-u[1]; n=math.hypot(dx,dy); dx/=n;dy/=n
        x,y=u[0]-54,u[1]-54; b=x*dx+y*dy; t=-b+math.sqrt(b*b-(x*x+y*y-r*r)); return u[0]+t*dx,u[1]+t*dy
    e=bout(p,q); f=bout(q,P(10,a+120))
    s+=f'<path d="M{q[0]:.2f},{q[1]:.2f}L{e[0]:.2f},{e[1]:.2f}A25,25 0 0,1 {f[0]:.2f},{f[1]:.2f}Z" fill="{c}" stroke="{C}" stroke-width="1.8" stroke-linejoin="round"/>'
I.append(('Objectif','Un appareil photo, en couleurs',C,s))
ACT=('Actuelle','',B,f'<circle cx="54" cy="54" r="24" fill="{C}"/><path d="M54,38.5V54L65.3,61" fill="none" stroke="#D2603A" stroke-width="5.6" stroke-linecap="round" stroke-linejoin="round"/>')
n=0
def ico(i,x,y,t,rond):
    global n;n+=1
    m='<circle cx="54" cy="54" r="36"/>' if rond else '<rect x="18" y="18" width="72" height="72" rx="20"/>'
    k=t/72
    return f'<g transform="translate({x-18*k} {y-18*k}) scale({k})"><clipPath id="c{n}">{m}</clipPath><g clip-path="url(#c{n})"><rect width="108" height="108" fill="{i[2]}"/>{i[3]}</g></g>'
W=1080
def txt(x,y,s,t,g=400,c='#23302F',a='start'): return f'<text x="{x}" y="{y}" font-family="Inter" font-size="{t}" font-weight="{g}" fill="{c}" text-anchor="{a}">{s}</text>'
o=[f'<rect width="{W}" height="2060" fill="#FFFFFF"/>']
for k,i in enumerate(I):
    if k<3: cx=190+350*k; y=60
    else: cx=340+400*(k-3); y=520
    o+=[ico(i,cx-130,y,260,False).replace('<g transform','<g filter="url(#o)" transform',1),txt(cx,y+325,f'{k+1}. {i[0]}',34,700,a='middle'),txt(cx,y+365,i[1],24,c='#5B6664',a='middle')]
o.append('<rect x="30" y="960" width="1020" height="1070" rx="48" fill="url(#f)"/>')
def rangee(y,rond,t):
    o.append(txt(80,y,t,28,600,'#fff'))
    for k,i in enumerate(I+[ACT]):
        x=170+290*(k%3)+0; yy=y+40+(k//3)*215
        cx=250+290*(k%3)
        o.append(ico(i,cx-78,yy,156,rond)); o.append(txt(cx,yy+190,str(k+1) if k<5 else 'Actuelle',28,600,'#fff','middle'))
rangee(1025,True,'Taille réelle, icônes rondes'); rangee(1535,False,'Taille réelle, icônes carrées')
open('p.svg','w').write(f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="2060"><defs><filter id="o" x="-20%" y="-20%" width="140%" height="140%"><feDropShadow dx="0" dy="1" stdDeviation="1.5" flood-opacity=".3"/></filter><linearGradient id="f" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#3B4A63"/><stop offset="1" stop-color="#7A5A78"/></linearGradient></defs>'+''.join(o)+'</svg>')
