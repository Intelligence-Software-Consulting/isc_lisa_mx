import numpy as np, json, os, glob, sys
os.environ["TF_CPP_MIN_LOG_LEVEL"]="3"
import tensorflow as tf
L=[l['id'].upper() for l in json.load(open('/mnt/project-files/lisa-mx/contracts/labels.v1.json'))['labels']]
model=tf.keras.models.load_model('/mnt/user-data/uploads/LSM_DATA_04_MODEL_VERSIONS/v46/LSTM_64_128/LSTM_64_128.h5',compile=False)
ST={0:"AYER LUNES YO BEBER FRIO HOY YO CANSADO",1:"HOY PERRO YO PELEAR YO BRAZO DOLOR AMBULANCIA RAPIDO",2:"AHORA YO MAL MAREO DOLOR HOSPITAL IR DOCTOR",
3:"HOY CAMARON COMER YO MAL EMERGENCIA",4:"HOY ESPOSA CONVULCIONES AMBULANCIA RAPIDO",5:"HOY TRABAJO YO MANO INFECCION DOCTOR VER RAPIDO"}
REF=dict(cx=0.511,cy=0.472,w=0.182)
def sh(k):  # shoulder center/width per frame (pose idx 11,12)
    p=k[:,:100].reshape(-1,25,4); ls,rs=p[:,11],p[:,12]
    ok=(ls[:,3]>0.5)&(rs[:,3]>0.5)&k[:,:100].any(1)
    return (ls[:,0]+rs[:,0])/2,(ls[:,1]+rs[:,1])/2,np.abs(ls[:,0]-rs[:,0]),ok
def align(k,mode):
    if mode=='none': return k
    cx,cy,w,ok=sh(k)
    if not ok.any(): return k
    if mode=='video':  # calibración fija: mediana del video
        cx=np.full(len(k),np.median(cx[ok])); cy=np.full(len(k),np.median(cy[ok])); w=np.full(len(k),np.median(w[ok]))
    elif mode=='translate':
        cx=np.full(len(k),np.median(cx[ok])); cy=np.full(len(k),np.median(cy[ok])); w=np.full(len(k),REF['w'])
    s=REF['w']/w
    out=k.copy()
    p=out[:,:100].reshape(-1,25,4); has=k[:,:100].any(1)
    for arr,n,st in [(p,25,4)]:
        arr[:,:,0]=np.where(has[:,None],(arr[:,:,0]-cx[:,None])*s[:,None]+REF['cx'],0)
        arr[:,:,1]=np.where(has[:,None],(arr[:,:,1]-cy[:,None])*s[:,None]+REF['cy'],0)
        arr[:,:,2]=arr[:,:,2]*s[:,None]
    out[:,:100]=p.reshape(-1,100)
    for off in (100,163):
        h=out[:,off:off+63].reshape(-1,21,3); hh=k[:,off:off+63].any(1)
        h[:,:,0]=np.where(hh[:,None],(h[:,:,0]-cx[:,None])*s[:,None]+REF['cx'],0)
        h[:,:,1]=np.where(hh[:,None],(h[:,:,1]-cy[:,None])*s[:,None]+REF['cy'],0)
        h[:,:,2]=h[:,:,2]*s[:,None]
        out[:,off:off+63]=h.reshape(-1,63)
    return out
def mirror(k):
    out=k.copy(); p=out[:,:100].reshape(-1,25,4); has=k[:,:100].any(1)
    p[:,:,0]=np.where(has[:,None],1-p[:,:,0],0)
    perm=[0,4,5,6,1,2,3,8,7,10,9,12,11,14,13,16,15,18,17,20,19,22,21,24,23]; p[:]=p[:,perm]
    out[:,:100]=p.reshape(-1,100)
    lh=k[:,100:163].copy(); rh=k[:,163:].copy()
    for h in (lh,rh):
        hh=h.any(1); r=h.reshape(-1,21,3); r[:,:,0]=np.where(hh[:,None],1-r[:,:,0],0)
    out[:,100:163]=rh; out[:,163:]=lh
    return out
def subsample(k,step): return k[::step]
def resample(k,src_fps,dst_fps=30):
    n=len(k); t=np.arange(n)/src_fps; tn=np.arange(0,t[-1],1/dst_fps)
    idx=np.clip(np.searchsorted(t,tn),0,n-1); return k[idx]  # vecino más cercano (sin interpolar ceros)
def windows(k):
    seq=[];W=[];F=[]
    for fc,x in enumerate(k,1):
        if x[:100].any() and x[100:].any(): seq.append(x); seq=seq[-30:]
        if fc%2==0 and len(seq)==30: W.append(np.array(seq)); F.append(fc)
    return F,W
CACHE={}
def probs(k,key):
    if key in CACHE: return CACHE[key]
    F,W=windows(k)
    P=model.predict(np.stack(W),batch_size=512,verbose=0) if W else np.zeros((0,150))
    CACHE[key]=(F,P); return F,P
def decide(F,P,thr=0.8,vote=10):
    toks=[];hist=[]
    for p in P:
        a=int(np.argmax(p)); hist.append(a); hist=hist[-vote:]
        mode=max(set(hist),key=hist.count)
        if len(hist)>=min(vote,3) and mode==a and p[a]>thr and (not toks or toks[-1]!=L[a]): toks.append(L[a])
    return toks
def lcs(a,b):
    d=[[0]*(len(b)+1) for _ in range(len(a)+1)]
    for i in range(len(a)):
        for j in range(len(b)): d[i+1][j+1]=d[i][j]+1 if a[i]==b[j] else max(d[i][j+1],d[i+1][j])
    return d[-1][-1]
files=sorted(glob.glob('kp/*.npy'))
def run(name,fn,thr=0.8,vote=10,show=False):
    TP=EM=GT=0; KD=0; KDn=0; rows=[]
    for f in files:
        b=os.path.basename(f)[:-4]; c=int(b.split('_')[1]); story=[w for w in ST[c].split() if w in L]
        k=fn(np.load(f)); F,P=probs(k,name+b)
        toks=decide(F,P,thr,vote); m=lcs(toks,story)
        TP+=m; EM+=len(toks); GT+=len(story); KD+=len(set(story)&set(toks)); KDn+=len(set(story))
        rows.append((b,toks,m,len(story)))
    prec=TP/max(EM,1); rec=TP/GT
    print(f"{name:40s} thr={thr} vote={vote}  recall(orden)={rec:.2f}  precision={prec:.2f}  palabras_emitidas={EM}  KD={KD/KDn:.2f}",flush=True)
    if show:
        for b,t,m,n in rows: print('   ',b,m,'/',n,' '.join(t))
    return rec,prec
if __name__=="__main__":
    # estadística de encuadre por video
    for f in files:
        cx,cy,w,ok=sh(np.load(f)); print(os.path.basename(f)[:40], 'cx=%.3f cy=%.3f w=%.3f'%(np.median(cx[ok]),np.median(cy[ok]),np.median(w[ok])), 'admit=%.2f'%np.mean([x[:100].any() and x[100:].any() for x in np.load(f)]))
    run('base',lambda k:k,show=True)
    run('align_video',lambda k:align(k,'video'),show=True)
    run('translate_only',lambda k:align(k,'translate'))
    run('mirror',mirror)
    for t in (0.6,0.7,0.9,0.95):
        run('base',lambda k:k,thr=t); run('align_video',lambda k:align(k,'video'),thr=t)
    run('fps15_sin_corregir',lambda k:subsample(k,2))
    run('fps15_resample30',lambda k:resample(subsample(k,2),15))
    run('fps20_sin_corregir',lambda k:k[np.round(np.arange(0,len(k),1.5)).astype(int)[np.round(np.arange(0,len(k),1.5)).astype(int)<len(k)]])
