import math
B,R,C,J,V='#24566B','#C4532D','#F4EFE4','#F2B441','#4F9A8B'
def pay(x,y,w,h,ciel,sol,sol2,soleil):
    # petite photo : ciel, soleil, deux collines
    b=y+h
    return (f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="2" fill="{ciel}"/><circle cx="{x+w*.74}" cy="{y+h*.3}" r="{h*.14}" fill="{soleil}"/>'
     f'<path d="M{x},{b-2}V{y+h*.72}L{x+w*.32},{y+h*.36}L{x+w*.72},{b}H{x+2}Q{x},{b} {x},{b-2}Z" fill="{sol}"/>'
     f'<path d="M{x+w*.42},{b}L{x+w*.7},{y+h*.58}L{x+w},{y+h*.84}V{b-2}Q{x+w},{b} {x+w-2},{b}Z" fill="{sol2}"/>')
I=[]
def g(id,c1,c2,x1=18,y1=18,x2=90,y2=90): return f'<linearGradient id="{id}" gradientUnits="userSpaceOnUse" x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}"><stop offset="0" stop-color="{c1}"/><stop offset="1" stop-color="{c2}"/></linearGradient>'
D=g('g1','#FF2D95','#FF8A00')+g('g2','#6A00FF','#00C2FF')+g('g4','#FFE600','#FF9D00')
W_='#FFFFFF'
def coche(c,l=5.8): return f'<path d="M50.5,59.5L57,66L68.5,53.5" fill="none" stroke="{c}" stroke-width="{l}" stroke-linecap="round" stroke-linejoin="round"/>'
def contour(c): return f'<path d="M37,64Q31,64 31,58V37Q31,31 37,31H58Q64,31 64,37" fill="none" stroke="{c}" stroke-width="4.8" stroke-linecap="round"/>'
def plein(c,x=30,y=30,w=36): return f'<rect x="{x}" y="{y}" width="{w}" height="{w}" rx="8" fill="{c}"/>'
def devant(c): return f'<rect x="41" y="41" width="37" height="37" rx="8" fill="{c}"/>'
def coche2(c): return f'<g transform="translate(0 0)">{coche(c,6.2)}</g>'
I.append(('Coucher de soleil','Rose vif et orange','url(#g1)',contour(W_)+devant(W_)+coche2('#FF2D95')))
I.append(('Électrique','Violet et bleu vif','url(#g2)',plein('#00F0FF')+f'<rect x="38.5" y="38.5" width="42" height="42" rx="10" fill="#3A1CFF"/>'+devant(W_)+coche2('#6A00FF')))
I.append(('Néon','Vert et rose sur noir','#12101F',contour('#FF2BD6')+'<rect x="43" y="43" width="33" height="33" rx="7" fill="#12101F" stroke="#39FF14" stroke-width="4.8"/>'+coche2('#39FF14')))
I.append(('Citron et fuchsia','Jaune vif, bleu et rose','url(#g4)',plein('#00B8F5')+devant('#FF1677')+coche2(W_)))
I.append(('Menthe et violet','Vert fluo, rose et violet','#1BF5A0',plein('#FF4FD8')+devant('#5B12FF')+coche2(W_)))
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
open('p.svg','w').write(f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="2060"><defs>'+D+'<filter id="o" x="-20%" y="-20%" width="140%" height="140%"><feDropShadow dx="0" dy="1" stdDeviation="1.5" flood-opacity=".3"/></filter><linearGradient id="f" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#3B4A63"/><stop offset="1" stop-color="#7A5A78"/></linearGradient></defs>'+''.join(o)+'</svg>')
