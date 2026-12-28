# Parses a sampled ART trace (version 2/3, dual clock) and prints where the main thread spends the time
import struct,sys,re,collections
b=open(sys.argv[1],'rb').read()
end=b.index(b'*end\n')+5; head=b[:end].decode('utf8','replace'); data=b[end:]
threads={};methods={};sec=None
for l in head.split('\n'):
    if l.startswith('*'): sec=l; continue
    if sec=='*threads' and '\t' in l: i,n=l.split('\t',1); threads[int(i)]=n
    if sec=='*methods' and '\t' in l:
        p=l.split('\t'); methods[int(p[0],16)]=(p[1]+'.'+p[2])
magic,ver,off,_=struct.unpack('<IHHQ',data[:16]); rec=struct.unpack('<H',data[16:18])[0] if ver>=3 else 14
pos=off; main=[k for k,v in threads.items() if v=='main'][0]
stack=[];incl=collections.Counter();selfw=collections.Counter();last=None;first=None;tl=[]
active=collections.Counter()
while pos+rec<=len(data):
    tid,m=struct.unpack('<HI',data[pos:pos+6]); cpu,wall=struct.unpack('<II',data[pos+6:pos+14]) if rec>=14 else (0,struct.unpack('<I',data[pos+6:pos+10])[0]); pos+=rec
    if tid!=main: continue
    name=methods.get(m&~3,'?'); act=m&3
    if stack: selfw[stack[-1][0]]+=wall-last
    last=wall
    if act==0: stack.append((name,wall))
    else:
        while stack:
            n,t=stack.pop()
            if not any(x[0]==n for x in stack): incl[n]+=wall-t; tl.append((t,wall-t,len(stack),n))
            if n==name: break
def show(title,c,flt=None,n=30):
    print('##',title)
    for k,v in [x for x in c.most_common() if not flt or re.search(flt,x[0])][:n]: print('%7.1f ms  %s'%(v/1000,k))
show('app methods, inclusive',incl,r'znestorov|astuetz|dragsort|nostra13',45)
show('all, self',selfw,None,25)
print('## timeline of lifecycle')
for t,d,dep,n in sorted(tl):
    if re.search(r'ActivityThread\.handle(BindApplication|LaunchActivity|ResumeActivity|StartActivity)|performTraversals|(GlobalEntity|HomeScreenSelect|Sofbus24|Sofbus24Fragment)\.on(Create|CreateView|Resume)$|onPostExecute',n) and d>3000: print('%7.0f +%6.0f %s%s'%(t/1000,d/1000,'  '*0,n))
