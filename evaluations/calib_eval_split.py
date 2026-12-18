from calib_eval import *
def align_running(k,win=60):
    cx,cy,w,ok=sh(k); n=len(k); CX=np.zeros(n);CY=np.zeros(n);Wd=np.zeros(n)
    hist=[]
    last=(REF['cx'],REF['cy'],REF['w'])
    for i in range(n):
        if ok[i]: hist.append((cx[i],cy[i],w[i])); hist=hist[-win:]
        if hist: a=np.median(np.array(hist),axis=0); last=tuple(a)
        CX[i],CY[i],Wd[i]=last
    out=k.copy(); s=REF['w']/Wd
    p=out[:,:100].reshape(-1,25,4); has=k[:,:100].any(1)
    p[:,:,0]=np.where(has[:,None],(p[:,:,0]-CX[:,None])*s[:,None]+REF['cx'],0)
    p[:,:,1]=np.where(has[:,None],(p[:,:,1]-CY[:,None])*s[:,None]+REF['cy'],0)
    p[:,:,2]*=s[:,None]; out[:,:100]=p.reshape(-1,100)
    for off in (100,163):
        h=out[:,off:off+63].reshape(-1,21,3); hh=k[:,off:off+63].any(1)
        h[:,:,0]=np.where(hh[:,None],(h[:,:,0]-CX[:,None])*s[:,None]+REF['cx'],0)
        h[:,:,1]=np.where(hh[:,None],(h[:,:,1]-CY[:,None])*s[:,None]+REF['cy'],0)
        h[:,:,2]*=s[:,None]; out[:,off:off+63]=h.reshape(-1,63)
    return out
def split(name,fn,thr):
    a=[0,0,0];b=[0,0,0]
    for f in files:
        bn=os.path.basename(f)[:-4]; c=int(bn.split('_')[1]); story=[w for w in ST[c].split() if w in L]
        F,P=probs(fn(np.load(f)),name+bn); t=decide(F,P,thr); m=lcs(t,story)
        d=b if 'SUJETO' in bn else a; d[0]+=m; d[1]+=len(story); d[2]+=len(t)
    print(f"{name:16s} thr={thr}: señante del entrenamiento recall {a[0]}/{a[1]} prec {a[0]/a[2]:.2f} | otros señantes recall {b[0]}/{b[1]} ({b[0]/b[1]:.0%}) prec {b[0]/max(b[2],1):.2f} emitidas {b[2]}")
for thr in (0.8,0.9):
    split('base',lambda k:k,thr); split('align_video',lambda k:align(k,'video'),thr); split('align_run60',align_running,thr); split('align_run30',lambda k:align_running(k,30),thr)
