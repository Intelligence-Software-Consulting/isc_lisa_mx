import numpy as np, json, os, sys, time
os.environ["TF_CPP_MIN_LOG_LEVEL"]="3"
import tensorflow as tf
from norm import normalize, normalize_v2, v2_from_norm, augment
tag=sys.argv[1]; use_norm=sys.argv[2]=='norm'; use_aug=sys.argv[3]=='aug'; EP=int(sys.argv[4])
tf.random.set_seed(0); rng=np.random.default_rng(0)
L=[l['id'] for l in json.load(open('/mnt/project-files/lisa-mx/contracts/labels.v1.json'))['labels']]
idx={l.lower():i for i,l in enumerate(L)}
X=[];Y=[]
for p in range(5):
    d=np.load(f'/mnt/user-data/uploads/11_LISA_MX/ml/_cache_train/v46_part{p}.npz'); X.append(d['X'].astype(np.float32)); Y+= [idx[y.lower()] for y in d['Y']]
X=np.concatenate(X); Y=np.array(Y); print(X.shape, len(set(Y)), flush=True)
V2=tag.startswith("v2")
if use_norm: X=normalize(X)
perm=rng.permutation(len(X)); nv=len(X)//10; va,trn=perm[:nv],perm[nv:]
m=tf.keras.Sequential([tf.keras.layers.Input((30,226)),tf.keras.layers.BatchNormalization(),
  tf.keras.layers.LSTM(64,return_sequences=True),tf.keras.layers.Dropout(0.2),tf.keras.layers.LSTM(128),tf.keras.layers.Dropout(0.2),
  tf.keras.layers.Dense(64,activation='relu'),tf.keras.layers.Dropout(0.2),tf.keras.layers.Dense(32,activation='relu'),tf.keras.layers.Dense(150,activation='softmax')])
m.compile(tf.keras.optimizers.Adam(1e-3),'sparse_categorical_crossentropy',metrics=['accuracy'])
for ep in range(EP):
    t=time.time(); Xt=X[trn]
    if use_aug: Xt=augment(Xt,rng)
    if V2: Xt=v2_from_norm(Xt)
    if ep==int(EP*0.7): m.optimizer.learning_rate.assign(3e-4)
    h=m.fit(Xt,Y[trn],batch_size=128,epochs=1,verbose=0,validation_data=(v2_from_norm(X[va]) if V2 else X[va],Y[va]))
    print(tag,ep,{k:round(v[-1],4) for k,v in h.history.items()},round(time.time()-t),'s',flush=True)
    if (ep+1)%10==0 or ep==EP-1: m.save(f'models/{tag}_ep{ep+1}.h5')
