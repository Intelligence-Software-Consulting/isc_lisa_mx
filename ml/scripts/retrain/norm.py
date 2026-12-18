import numpy as np
ASPECT=9/16  # alto/ancho de la imagen (16:9 horizontal)
PAIRS=[(1,4),(2,5),(3,6),(7,8),(9,10),(11,12),(13,14),(15,16),(17,18),(19,20),(21,22),(23,24)]
def masks(X):
    pm=np.abs(X[...,:100]).sum(-1)>0; lm=np.abs(X[...,100:163]).sum(-1)>0; rm=np.abs(X[...,163:]).sum(-1)>0
    return pm,lm,rm
def normalize(X,aspect=ASPECT):
    """X: (N,30,226) crudo de MediaPipe -> normalizado por ventana: centro y ancho de hombros (mediana)."""
    X=X.astype(np.float32).copy(); N=len(X)
    pm,lm,rm=masks(X)
    P=X[...,:100].reshape(N,30,25,4)
    ls,rs=P[:,:,11],P[:,:,12]
    cx=(ls[...,0]+rs[...,0])/2; cy=(ls[...,1]+rs[...,1])/2; w=np.hypot(ls[...,0]-rs[...,0],(ls[...,1]-rs[...,1])*aspect)
    cxm=np.array([np.median(cx[i][pm[i]]) if pm[i].any() else 0.5 for i in range(N)])
    cym=np.array([np.median(cy[i][pm[i]]) if pm[i].any() else 0.5 for i in range(N)])
    wm=np.array([max(np.median(w[i][pm[i]]),0.05) if pm[i].any() else 0.18 for i in range(N)])
    def tf(A,m):  # A (N,30,K,>=3)
        A[...,0]=np.where(m[...,None],(A[...,0]-cxm[:,None,None])/wm[:,None,None],0)
        A[...,1]=np.where(m[...,None],(A[...,1]-cym[:,None,None])*aspect/wm[:,None,None],0)
        A[...,2]=np.where(m[...,None],A[...,2]/wm[:,None,None],0)
    tf(P,pm); X[...,:100]=P.reshape(N,30,100)
    H=X[...,100:163].reshape(N,30,21,3); tf(H,lm); X[...,100:163]=H.reshape(N,30,63)
    H=X[...,163:].reshape(N,30,21,3); tf(H,rm); X[...,163:]=H.reshape(N,30,63)
    return X
def augment(X,rng):
    """X normalizado (N,30,226). Devuelve copia aumentada."""
    X=X.copy(); N=len(X)
    pm,lm,rm=masks(X)
    # espejo (zurdos)
    mir=rng.random(N)<0.3
    if mir.any():
        Y=X[mir]; P=Y[...,:100].reshape(-1,30,25,4); P[...,0]*=-1
        perm=list(range(25))
        for a,b in PAIRS: perm[a],perm[b]=b,a
        P[:]=P[:,:,perm]; Y[...,:100]=P.reshape(-1,30,100)
        L=Y[...,100:163].reshape(-1,30,21,3).copy(); R=Y[...,163:].reshape(-1,30,21,3).copy(); L[...,0]*=-1; R[...,0]*=-1
        Y[...,100:163]=R.reshape(-1,30,63); Y[...,163:]=L.reshape(-1,30,63); X[mir]=Y
        pm,lm,rm=masks(X)
    # escala, rotación, desplazamiento
    s=rng.uniform(0.85,1.15,N); sy=s*rng.uniform(0.92,1.08,N); th=np.deg2rad(rng.normal(0,6,N)); tx=rng.uniform(-0.15,0.15,N); ty=rng.uniform(-0.15,0.15,N)
    c,sn=np.cos(th),np.sin(th)
    def geo(A,m):
        x,y=A[...,0].copy(),A[...,1].copy()
        sh=(N,)+(1,)*(x.ndim-1)
        xr=(c.reshape(sh)*x-sn.reshape(sh)*y)*s.reshape(sh)+tx.reshape(sh)
        yr=(sn.reshape(sh)*x+c.reshape(sh)*y)*sy.reshape(sh)+ty.reshape(sh)
        A[...,0]=np.where(m[...,None],xr,0); A[...,1]=np.where(m[...,None],yr,0); A[...,2]=np.where(m[...,None],A[...,2]*s.reshape(sh),0)
        A[...,:3]+=np.where(m[...,None,None],rng.normal(0,0.02,A[...,:3].shape),0)
    P=X[...,:100].reshape(N,30,25,4); geo(P,pm); X[...,:100]=P.reshape(N,30,100)
    for off,m in ((100,lm),(163,rm)):
        H=X[...,off:off+63].reshape(N,30,21,3); geo(H,m); X[...,off:off+63]=H.reshape(N,30,63)
    # velocidad: re-muestreo temporal (vecino más cercano para no mezclar ceros)
    sp=rng.uniform(0.8,1.25,N)
    for i in np.where(np.abs(sp-1)>0.05)[0]:
        idx=np.clip(np.round(14.5+(np.arange(30)-14.5)*sp[i]).astype(int),0,29); X[i]=X[i][idx]
    # caída de una mano en algunos cuadros
    for i in np.where(rng.random(N)<0.15)[0]:
        a=rng.integers(0,27); b=a+rng.integers(2,6); off=100 if rng.random()<0.5 else 163
        X[i,a:b,off:off+63]=0
    return X.astype(np.float32)

def normalize_v2(X,aspect=ASPECT):
    """v2: como normalize, más (a) cada mano expresada como muñeca en coords del cuerpo + forma local
    (dedos relativos a la muñeca, escalados por el tamaño de la mano) y (b) visibility fija en 1 si hay pose."""
    return v2_from_norm(normalize(X,aspect))

def v2_from_norm(Xn):
    Xn=Xn.copy(); N=len(Xn)
    pm,lm,rm=masks(Xn)
    P=Xn[...,:100].reshape(N,30,25,4); P[...,3]=np.where(pm[...,None],1.0,0.0); Xn[...,:100]=P.reshape(N,30,100)
    for off,m in ((100,lm),(163,rm)):
        H=Xn[...,off:off+63].reshape(N,30,21,3)
        wr=H[:,:,0:1,:]
        size=np.linalg.norm(H[:,:,9,:2]-H[:,:,0,:2],axis=-1)  # muñeca -> base del dedo medio
        size=np.maximum(size,1e-3)[...,None,None]
        loc=(H[:,:,1:,:]-wr)/size*0.25
        H[:,:,1:,:]=np.where(m[...,None,None],loc,0)
        Xn[...,off:off+63]=H.reshape(N,30,63)
    return Xn
