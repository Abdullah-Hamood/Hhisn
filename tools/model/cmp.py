import sys, numpy as np, time, glob, os
import tensorflow as tf
it=tf.lite.Interpreter(model_path=sys.argv[1], num_threads=4); it.allocate_tensors()
i=it.get_input_details()[0]; o=it.get_output_details()[0]
print('in',i['shape'],i['dtype'],'out',o['shape'],o['dtype'])
for f in sorted(glob.glob(sys.argv[2]+'/*.npy')):
    x=(np.load(f).astype(np.float32)/255.0)[None]
    it.set_tensor(i['index'],x); it.invoke(); y=it.get_tensor(o['index'])[0]
    print(os.path.basename(f), ' '.join(f'{v:.4f}' for v in y))
x=np.random.rand(1,224,224,3).astype(np.float32); it.set_tensor(i['index'],x)
t=time.time()
for _ in range(50): it.invoke()
print('ms/inference x86 4 threads', (time.time()-t)/50*1000)
