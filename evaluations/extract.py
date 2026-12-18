import cv2, numpy as np, mediapipe as mp, sys
mp_h=mp.solutions.holistic
def kp(r):
    rh=np.array([[l.x,l.y,l.z] for l in r.right_hand_landmarks.landmark]).flatten() if r.right_hand_landmarks else np.zeros(63)
    lh=np.array([[l.x,l.y,l.z] for l in r.left_hand_landmarks.landmark]).flatten() if r.left_hand_landmarks else np.zeros(63)
    pose=np.array([[l.x,l.y,l.z,l.visibility] for i,l in enumerate(r.pose_landmarks.landmark) if i<25 or i>32]).flatten() if r.pose_landmarks else np.zeros(100)
    return np.concatenate([pose,lh,rh])
base='/mnt/user-data/uploads/PhD/MSL-150/data/cases'
for mode in sys.argv[1:]:
    for i in range(6):
        cap=cv2.VideoCapture(f'{base}/CASO_{i}_blur.mp4'); out=[]
        with mp_h.Holistic(min_detection_confidence=0.85,min_tracking_confidence=0.25,model_complexity=0) as h:
            while True:
                ok,f=cap.read()
                if not ok: break
                if mode=='resize800x500': f=cv2.resize(f,(800,500))
                img=cv2.cvtColor(f,cv2.COLOR_BGR2RGB); img.flags.writeable=False
                out.append(kp(h.process(img)))
        np.save(f'/home/user/lsmeval/kp_{mode}_{i}.npy',np.array(out,dtype=np.float32)); print(mode,i,len(out),flush=True)
