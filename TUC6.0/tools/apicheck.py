"""Is every call from compiled classes into java.*, javax.* and android.* there in the oldest Android we run on?

Lint looks at :app only; :core is plain Java to it, so a call that Android 11 lacks went unseen there
(InputStream.readNBytes: looking things up failed on Android 11 and 12).

  ./gradlew :app:compileDebugKotlin
  python3 tools/apicheck.py $ANDROID_HOME/platforms/android-35/data/api-versions.xml 30 core/build/classes/kotlin/main app/build/tmp/kotlin-classes/debug

Prints (version it came with, class, method) and where it is used. MISSING: not in the public list, look by hand.
"""
import subprocess,sys,re,glob,os
import xml.etree.ElementTree as E
x,least=sys.argv[1],int(sys.argv[2]); dirs=sys.argv[3:]
api={}
for c in E.parse(x).getroot().findall('class'):
    s=int(c.get('since','1').split('.')[0]); m={}
    for e in c:
        if e.tag in('method','field'): m[e.get('name')]=int(e.get('since',str(s)).split('.')[0])
    api[c.get('name')]=(s,m,[e.get('name') for e in c if e.tag in('extends','implements')])
def find(c,n,seen=()):
    if c not in api: return None
    s,m,up=api[c]
    if n in m: return max(m[n],0)
    r=[v for u in up if (v:=find(u,n)) is not None]
    return min(r) if r else None
files=[f for d in dirs for f in glob.glob(d+'/**/*.class',recursive=True)]
bad={}
for i in range(0,len(files),200):
    out=subprocess.run(['javap','-c','-p',*files[i:i+200]],capture_output=True,text=True).stdout
    cur=''
    for l in out.splitlines():
        if re.match(r'^(public |final |abstract |class |interface |static )',l): cur=l.split('{')[0].strip()[-90:]
        m=re.search(r'// (?:Interface)?Method ((?:java|javax|android)/[\w/$]+)\."?([\w<>$]+)"?:(\S+)',l)
        if not m: continue
        c,n,d=m.groups()
        v=find(c,n+d)
        if v is None: bad.setdefault(('MISSING',c,n+d),set()).add(cur)
        elif v>least: bad.setdefault((v,c,n+d),set()).add(cur)
print(len(files),'classes')
for k,v in sorted(bad.items(),key=str): print(k,sorted(v)[:3])
