"""Prints events of a JFR file with no JVM: jfr.py <file> <event type> [...]; with no type, a count of each."""
import struct,sys,collections
class B:
    def __init__(s,b,p=0): s.b=b; s.p=p
    def u1(s): v=s.b[s.p]; s.p+=1; return v
    def var(s):
        r=0
        for i in range(8):
            x=s.u1(); r|=(x&0x7f)<<(7*i)
            if x<128: return r
        return r|s.u1()<<56
    def svar(s): v=s.var(); return v-(1<<64) if v>>63 else v
    def string(s,strs=None):
        k=s.u1()
        if k==0: return None
        if k==1: return ''
        if k==2: return ('ref',s.var())
        n=s.var()
        if k==3: r=s.b[s.p:s.p+n].decode('utf8','replace'); s.p+=n; return r
        if k==4: return ''.join(chr(s.var()) for _ in range(n))
        if k==5: r=s.b[s.p:s.p+n].decode('latin1'); s.p+=n; return r
        raise Exception('string %d'%k)
def chunks(b):
    p=0
    while p<len(b):
        assert b[p:p+4]==b'FLR\0'; size,cp,meta=struct.unpack('>qqq',b[p+8:p+32]); yield b[p:p+size],cp,meta; p+=size
def element(r,S):
    name=S[r.var()]; at={}
    for _ in range(r.var()): k=S[r.var()]; at[k]=S[r.var()]
    return name,at,[element(r,S) for _ in range(r.var())]
def run(path,want):
    for b,cpo,mo in chunks(open(path,'rb').read()):
        r=B(b,mo); r.var(); r.var(); r.var(); r.var(); r.var(); S=[r.string() for _ in range(r.var())]; root=element(r,S)
        T={}
        for c in [x for x in root[2] if x[0]=='metadata'][0][2]:
            if c[0]=='class': T[int(c[1]['id'])]=(c[1]['name'],[(f[1]['name'],int(f[1]['class']),f[1].get('constantPool')=='true',int(f[1].get('dimension','0'))) for f in c[2] if f[0]=='field'],c[1].get('simpleType')=='true')
        P=collections.defaultdict(dict)
        def val(r,t,cp,dim):
            if dim: return [val(r,t,cp,0) for _ in range(r.var())]
            if cp: return ('cp',t,r.var())
            n,fs,simple=T[t]
            if n=='java.lang.String': return r.string()
            if n=='boolean' or n=='byte': return r.u1()
            if n=='float': v=struct.unpack('>f',b[r.p:r.p+4])[0]; r.p+=4; return v
            if n=='double': v=struct.unpack('>d',b[r.p:r.p+8])[0]; r.p+=8; return v
            if n in('long','int','short','char'): return r.svar()
            return {f:val(r,c,k,d) for f,c,k,d in fs}
        o=cpo
        while True:
            r=B(b,o); r.var(); r.var(); r.var(); r.var(); delta=r.svar(); r.u1()
            for _ in range(r.var()):
                t=r.var()
                for _ in range(r.var()): i=r.var(); P[t][i]=val(r,t,False,0)
            if not delta: break
            o+=delta
        def res(v,d=0):
            if isinstance(v,tuple) and v[0]=='cp': v=P[v[1]].get(v[2]); return res(v,d+1) if d<16 else '..'
            if isinstance(v,dict):
                if 'string' in v: return v['string']
                if 'name' in v and 'descriptor' in v and 'type' in v: return str(res(v['type'],d+1))+'.'+str(res(v['name'],d+1))
                if 'name' in v and 'package' in v: return res(v['name'],d+1)
                return {k:res(x,d+1) for k,x in v.items()} if d<12 else '..'
            return [res(x,d+1) for x in v] if isinstance(v,list) else v
        n=collections.Counter(); p=68
        while p<len(b):
            r=B(b,p); size=r.var()
            if not size: break
            t=r.var(); name=T.get(t,('meta',))[0]; n[name]+=1
            if name in want: print(name,{f:res(val(r,c,k,d)) for f,c,k,d in T[t][1]})
            p+=size
        if not want: print(n.most_common(60))
run(sys.argv[1],sys.argv[2:])
