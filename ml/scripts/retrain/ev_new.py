import numpy as np, json, os, glob, sys
os.environ["TF_CPP_MIN_LOG_LEVEL"]="3"
import tensorflow as tf
from norm import normalize, normalize_v2
L=[l['id'].upper() for l in json.load(open('/mnt/project-files/lisa-mx/contracts/labels.v1.json'))['labels']]
ST={0:"AYER LUNES YO BEBER FRIO HOY YO CANSADO",1:"HOY PERRO YO PELEAR YO BRAZO DOLOR AMBULANCIA RAPIDO",2:"AHORA YO MAL MAREO DOLOR HOSPITAL IR DOCTOR",
3:"HOY CAMARON COMER YO MAL EMERGENCIA",4:"HOY ESPOSA CONVULCIONES AMBULANCIA RAPIDO",5:"HOY TRABAJO YO MANO INFECCION DOCTOR VER RAPIDO"}
def windows(k):
    seq=[];W=[];F=[]
    for fc,x in enumerate(k,1):
        if x[:100].any() and x[100:].any(): seq.append(x); seq=seq[-30:]
        if fc%2==0 and len(seq)==30: W.append(np.array(seq)); F.append(fc)
    return F,np.array(W,dtype=np.float32)
def decide(P,thr,vote=10):
    toks=[];hist=[]
    for p in P:
        a=int(np.argmax(p)); hist.append(a); hist=hist[-vote:]
        mode=max(set(hist),key=hist.count)
        if len(hist)>=3 and mode==a and p[a]>thr and (not toks or toks[-1]!=L[a]): toks.append(L[a])
    return toks
def lcs(a,b):
    d=[[0]*(len(b)+1) for _ in range(len(a)+1)]
    for i in range(len(a)):
        for j in range(len(b)): d[i+1][j+1]=d[i][j]+1 if a[i]==b[j] else max(d[i][j+1],d[i+1][j])
    return d[-1][-1]
files=sorted(glob.glob('kp/*.npy'))
def evaluate(path,use_norm,thrs=(0.8,0.9),show=False):
    m=tf.keras.models.load_model(path,compile=False); out={}
    PP={}
    for f in files:
        F,W=windows(np.load(f)); 
        if use_norm: W=normalize_v2(W) if "v2" in os.path.basename(path) else normalize(W)
        PP[f]=m.predict(W,batch_size=512,verbose=0)
    for thr in thrs:
        a=[0,0,0];b=[0,0,0];rows=[]
        for f in files:
            bn=os.path.basename(f)[:-4]; c=int(bn.split('_')[1]); story=[w for w in ST[c].split() if w in L]
            t=decide(PP[f],thr); mm=lcs(t,story); d=b if 'SUJETO' in bn else a; d[0]+=mm; d[1]+=len(story); d[2]+=len(t); rows.append((bn,mm,len(story),t))
        print(f"{os.path.basename(path):24s} thr={thr}: entrenamiento {a[0]}/{a[1]} prec {a[0]/max(a[2],1):.2f} | otros señantes {b[0]}/{b[1]} ({b[0]/b[1]:.0%}) prec {b[0]/max(b[2],1):.2f} emitidas {b[2]}",flush=True)
        out[thr]=dict(train=a,others=b,rows=rows)
        if show:
            for r in rows: print('   ',r[0],r[1],'/',r[2],' '.join(r[3]))
    return out
if __name__=="__main__":
    evaluate(sys.argv[1], sys.argv[2]=='norm', show=len(sys.argv)>3)
