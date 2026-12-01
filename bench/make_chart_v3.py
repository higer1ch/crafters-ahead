# Генератор графика «с модом / без мода» для Modrinth: SVG в HTML → PNG через Edge headless
import statistics as st, sys
# v3 (0.5.0): без мода — все 10 прогонов (results.csv + results_0.5.0.csv), с модом — прогоны 0.5.0 после правки (bench-v06-*).
# Ожидание on-4 не берём: в него попали данные брошенного прогона on-3 (время стройки при этом верное).
import csv
rows=[r for f in ("results.csv","results_0.5.0.csv") for r in csv.DictReader(open(f,encoding="utf-8")) if r["minutes"]]
off=[r for r in rows if r["mode"]=="off"]; on=[r for r in rows if r["mode"]=="on" and r["world"].startswith("bench-v06")]
runs_off_build=[float(r["minutes"]) for r in off]; runs_on_build=[float(r["minutes"]) for r in on]
runs_off_wait=[int(r["wait_ticks"])/1200 for r in off]
runs_on_wait=[int(r["wait_ticks"])/1200 for r in on if r["world"]!="bench-v06-on-4"]
PCT=round(100*(1-st.mean(runs_on_build)/st.mean(runs_off_build)))
T={
 "ru":dict(title=f"В среднем стройка занимает на {PCT}% меньше времени",
   sub="Crafters Ahead заранее заказывает ремесленникам то, что строителю понадобится позже",
   g1="Время стройки дома", g2="Строитель ждал материалы", off="Без мода", on="С модом", unit="мин",
   note="10 прогонов без мода, 6 с модом (v0.5.0) · один и тот же шаблон колонии · Жилой дом ур. 1, стиль Medieval Spruce · игровые минуты",
   legend_dot="отдельный прогон", legend_bar="среднее", dec=","),
 "en":dict(title=f"On average, a house takes {PCT}% less time to build",
   sub="Crafters Ahead pre-orders from crafters what the builder will need later",
   g1="Time to build a house", g2="Builder waiting for materials", off="Without mod", on="With mod", unit="min",
   note="10 runs without the mod, 6 with it (v0.5.0) · identical colony template · Residence L1, Medieval Spruce style · in-game minutes",
   legend_dot="single run", legend_bar="average", dec="."),
}
SURF="#151515"; INK="#f0efec"; INK2="#b9b8b2"; MUTED="#7d7c77"; GRID="#2a2a28"; OFF="#7a7a76"; ON="#6ea63f"
W,H=1600,900
def f(x,d): return f"{x:.1f}".replace(".",d)
def build(lang):
    t=T[lang]; X0,X1,Y0,Y1=150,1460,300,760   # plot area: y=Y1 is 0 min, Y0 is 60 min
    ymax=60; sy=lambda v: Y1-(v/ymax)*(Y1-Y0)
    out=[f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" viewBox="0 0 {W} {H}" font-family="Segoe UI, Inter, Arial, sans-serif">',
         f'<rect width="{W}" height="{H}" fill="{SURF}"/>',
         f'<text x="80" y="110" font-size="52" font-weight="700" fill="{INK}">{t["title"]}</text>',
         f'<text x="80" y="160" font-size="28" fill="{INK2}">{t["sub"]}</text>']
    # legend: series + dot meaning (пункт «среднее» убран — путался с «Без мода»)
    lx=80; ly=225
    out+= [f'<rect x="{lx}" y="{ly-18}" width="22" height="22" rx="4" fill="{OFF}"/><text x="{lx+32}" y="{ly}" font-size="24" fill="{INK}">{t["off"]}</text>',
           f'<rect x="{lx+230}" y="{ly-18}" width="22" height="22" rx="4" fill="{ON}"/><text x="{lx+262}" y="{ly}" font-size="24" fill="{INK}">{t["on"]}</text>',
           f'<circle cx="{lx+480}" cy="{ly-7}" r="7" fill="{INK}" stroke="{SURF}" stroke-width="2"/><text x="{lx+496}" y="{ly}" font-size="24" fill="{INK2}">{t["legend_dot"]}</text>']
    # grid + y labels
    for v in (0,20,40,60):
        y=sy(v); out.append(f'<line x1="{X0}" x2="{X1}" y1="{y}" y2="{y}" stroke="{GRID if v else "#45443f"}" stroke-width="{1 if v else 2}"/>')
        out.append(f'<text x="{X0-18}" y="{y+8}" font-size="22" fill="{MUTED}" text-anchor="end">{v} {t["unit"]}</text>')
    groups=[(t["g1"],runs_off_build,runs_on_build),(t["g2"],runs_off_wait,runs_on_wait)]
    gw=(X1-X0)/2; bw=170; gap=4
    for gi,(name,off,on) in enumerate(groups):
        cx=X0+gw*gi+gw/2
        mo,mn=st.mean(off),st.mean(on); pct=round(100*(1-mn/mo))
        for k,(vals,col,label) in enumerate(((off,OFF,t["off"]),(on,ON,t["on"]))):
            x=cx-bw-gap/2 if k==0 else cx+gap/2; m=st.mean(vals); yt=sy(m); r=6
            out.append(f'<path d="M{x},{Y1} L{x},{yt+r} Q{x},{yt} {x+r},{yt} L{x+bw-r},{yt} Q{x+bw},{yt} {x+bw},{yt+r} L{x+bw},{Y1} Z" fill="{col}"/>')
            # среднее — внутри столбика у основания, чтобы не спорить с точками прогонов
            out.append(f'<text x="{x+bw/2}" y="{Y1-28}" font-size="34" font-weight="700" fill="#ffffff" text-anchor="middle">{f(m,t["dec"])}</text>')
            out.append(f'<text x="{x+bw/2}" y="{Y1-62}" font-size="22" fill="#ffffff" fill-opacity="0.85" text-anchor="middle">{t["unit"]}</text>')
            for j,v in enumerate(vals):   # точки прогонов, слегка разнесены по горизонтали
                px=x+bw/2+(j-(len(vals)-1)/2)*(min(22,140/max(1,len(vals)-1)))
                out.append(f'<circle cx="{px}" cy="{sy(v)}" r="7" fill="{INK}" stroke="{SURF}" stroke-width="2.5"/>')
            out.append(f'<text x="{x+bw/2}" y="{Y1+36}" font-size="24" fill="{INK2}" text-anchor="middle">{label}</text>')
        out.append(f'<text x="{cx}" y="{Y1+80}" font-size="30" font-weight="600" fill="{INK}" text-anchor="middle">{name}</text>')
        # дельта справа от пары
        dx=cx+bw+34; dy=sy(mn)
        out.append(f'<text x="{dx}" y="{dy+12}" font-size="44" font-weight="700" fill="{INK}">−{pct}%</text>')
    out.append(f'<text x="80" y="{H-30}" font-size="20" fill="{MUTED}">{t["note"]}</text>')
    out.append('</svg>')
    return "\n".join(out)
for lang in ("ru","en"):
    open(f"chart_{lang}_v3.html","w",encoding="utf-8").write('<!doctype html><meta charset="utf-8"><style>html,body{margin:0;background:'+SURF+'}</style>'+build(lang))
print("ok")
