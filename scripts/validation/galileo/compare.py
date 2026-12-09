from pathlib import Path
import argparse, csv, gzip, hashlib, math, os, statistics, subprocess, tempfile, datetime, json
from collections import defaultdict
p=argparse.ArgumentParser()
p.add_argument("--repo",type=Path,required=True)
p.add_argument("--data",type=Path,required=True)
a=p.parse_args()
root=a.data
expected_hashes={'broadcast.rnx.gz':'366310601578c2fa58e79a3732d07c39298f63405da1f6b1e00a65ca65fb7405','precise.sp3':'ef0140b7569fb490e20faef5673a72153cd3d34d60e788974d3428feec2c5eb2'}
for name,expected in expected_hashes.items():
    assert hashlib.sha256((root/name).read_bytes()).hexdigest()==expected, name
origin=datetime.datetime(2023,2,12)
def sow(t):return (t-origin).total_seconds()
def number(s):return float(s.replace("D","E"))
def fields(l):return [number(l[i:i+19]) for i in range(4,80,19) if l[i:i+19].strip()]
nav=defaultdict(list)
lines=gzip.decompress((root/"broadcast.rnx.gz").read_bytes()).decode().splitlines()
for j,l in enumerate(lines):
    if not (l.startswith("E") and l[3:4]==" " and l[1:3].isdigit()):continue
    try:
        id=int(l[1:3]); toc=sow(datetime.datetime(*map(int,l[4:23].split())))
        af=[number(l[i:i+19]) for i in (23,42,61)]
        iod,crs,dn,m0=fields(lines[j+1])
        cuc,e,cus,sqa=fields(lines[j+2])
        toe,cic,node,cis=fields(lines[j+3])
        inc,crc,w,ndot=fields(lines[j+4])
        idot,src,week,_=fields(lines[j+5])
        sisa,health,bgd_a,bgd_b=fields(lines[j+6])
        tx=fields(lines[j+7])[0]
    except (ValueError,IndexError):continue
    if int(week)!=2249 or not (int(src)&512 and int(src)&5) or health!=0:continue
    if not 0<=toc<604800:continue
    if not 0<=tx<604800:continue
    nav[id].append((tx,toe,toc,[id,iod,toe,m0,e,sqa,node,inc,w,idot,ndot,dn,cuc,cus,crc,crs,cic,cis,toc,*af]))
refs=[]; selected=[]
for l in (root/"precise.sp3").read_text().splitlines():
    if l.startswith("*"):
        z=l[1:].split()
        t=sow(datetime.datetime(*map(int,z[:5]),int(float(z[5]))))
    if not l.startswith("PE"):continue
    id=int(l[2:4])
    pos=[number(l[i:i+14]) for i in (4,18,32,46)]
    if not all(math.isfinite(x) for x in pos) or any(abs(x)>=999999 for x in pos):continue
    if math.hypot(*pos[:3])<20000:continue
    options=[n for n in nav[id] if n[0]<=t and abs(t-n[1])<=7200 and abs(t-n[2])<=7200]
    if not options:continue
    n=max(options,key=lambda n:(n[0],n[1],n[2]))
    k=len(refs);refs.append((t,id,[v*1000 for v in pos[:3]],pos[3]*1e-6));selected.append([k,*n[3],t])
assert len(refs)>1000 and len({r[1] for r in refs})>15
cache=Path.home()/".gradle/caches/modules-2/files-2.1"
def jar(s):
    f=list((cache/s).rglob("*.jar"));assert len(f)==1,(s,len(f));return str(f[0])
std=jar("org.jetbrains.kotlin/kotlin-stdlib/2.4.0");cor=jar("org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.9.0")
js=jar("org.json/json/20240303");ann=jar("org.jetbrains/annotations/13.0")
compiler=jar("org.jetbrains.kotlin/kotlin-compiler-embeddable/2.4.0");runtime=jar("org.jetbrains.kotlin/kotlin-script-runtime/2.4.0");reflect=jar("org.jetbrains.kotlin/kotlin-reflect/1.6.10")
cp=os.pathsep.join([std,js,ann]);cc=os.pathsep.join([compiler,std,cor,runtime,reflect,ann])
with tempfile.TemporaryDirectory(prefix="galileo-sp3-") as tmp:
    tmp=Path(tmp);inp=tmp/"input.csv";out=tmp/"output.csv";classes=tmp/"classes";classes.mkdir()
    with inp.open("w",newline="") as f:csv.writer(f).writerows(selected)
    source=a.repo/"app/src/main/kotlin/horizon/observatory/analysis/gnss"
    runner=Path(__file__).with_name("PublicGalileoReplay.kt")
    subprocess.run(["java","-cp",cc,"org.jetbrains.kotlin.cli.jvm.K2JVMCompiler","-no-stdlib","-no-reflect","-jvm-target","17","-classpath",cp,"-d",str(classes),str(source/"GnssNavigationMessageDecoder.kt"),str(source/"GalileoCedAssembler.kt"),str(source/"GalileoSatellitePropagator.kt"),str(runner)],check=True,timeout=90)
    subprocess.run(["java","-cp",str(classes)+os.pathsep+cp,"horizon.observatory.analysis.gnss.PublicGalileoReplayKt",str(inp),str(out)],check=True,timeout=30)
    byepoch=defaultdict(list); residuals=[]; seen=set()
    for row in csv.reader(out.open()):
        k=int(row[0]);assert k not in seen;seen.add(k)
        t,id,xyz,clk=refs[k]
        x,y,z,c=map(float,row[1:])
        d=math.dist((x,y,z),xyz);cl=(c-clk)*1e9
        byepoch[t].append(cl);residuals.append((t,id,d,cl))
    assert len(seen)==len(refs),(len(seen),len(refs))
    def stats(x):
        x=sorted(x);return dict(n=len(x),median=statistics.median(x),p95=x[math.ceil(.95*len(x))-1],max=x[-1],rms=math.sqrt(statistics.mean(v*v for v in x)))
    med={t:statistics.median(v) for t,v in byepoch.items() if len(v)>=4}
    report={"input_sha256":{n:hashlib.sha256((root/n).read_bytes()).hexdigest() for n in ("broadcast.rnx.gz","precise.sp3")},"selected":len(refs),"satellites":len({r[1] for r in residuals}),"epochs":len(byepoch),"position_uncorrected_m":stats([r[2] for r in residuals]),"clock_absolute_ns":stats([abs(r[3]) for r in residuals]),"clock_epoch_median_removed_ns":stats([abs(r[3]-med[r[0]]) for r in residuals if r[0] in med]),"worst_position_samples":[{"gps_week_seconds":r[0],"svid":r[1],"position_m":r[2],"clock_ns":r[3]} for r in sorted(residuals,key=lambda r:r[2],reverse=True)[:5]],"limitations":"No APC/CoM or BGD conversion; clock epoch median removal is descriptive, not absolute accuracy; historical RINEX not handset decoder replay; SP3 mirror not independently authenticated."}
    print(json.dumps(report,indent=2))
    (root/"residual_summary.json").write_text(json.dumps(report,indent=2))
