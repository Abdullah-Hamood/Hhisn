import sys, os, json, numpy as np
os.environ['TF_CPP_MIN_LOG_LEVEL']='3'
import tensorflow as tf
d,out=sys.argv[1],sys.argv[2]
mj=json.load(open(os.path.join(d,'model.json')))
buf=b''.join(open(os.path.join(d,os.path.basename(p)),'rb').read() for g in mj['weightsManifest'] for p in g['paths'])
W={};off=0
for g in mj['weightsManifest']:
  for w in g['weights']:
    n=int(np.prod(w['shape'])) if w['shape'] else 1
    q=w.get('quantization')
    if q:
      dt={'uint8':np.uint8,'uint16':np.uint16,'float16':np.float16}[q['dtype']]
      a=np.frombuffer(buf,dtype=dt,count=n,offset=off); off+=a.nbytes
      a=a.astype(np.float32) if q['dtype']=='float16' else a.astype(np.float32)*q['scale']+q['min']
    elif w['dtype']=='int32':
      a=np.frombuffer(buf,dtype=np.int32,count=n,offset=off); off+=a.nbytes
    else:
      a=np.frombuffer(buf,dtype=np.float32,count=n,offset=off); off+=a.nbytes
    W[w['name']]=a.reshape(w['shape'])
assert off==len(buf),(off,len(buf))
nodes={n['name']:n for n in mj['modelTopology']['node']}
def attr(n,k,default=None):
  a=n.get('attr',{}).get(k)
  if a is None: return default
  if 'list' in a:
    l=a['list']; 
    if 'i' in l: return [int(x) for x in l['i']]
    if 's' in l: return [__import__('base64').b64decode(x).decode() for x in l['s']]
    return []
  if 's' in a: return __import__('base64').b64decode(a['s']).decode()
  if 'i' in a: return int(a['i'])
  if 'f' in a: return float(a['f'])
  if 'b' in a: return a['b']
  return a
def act(x,ops,n):
  for o in ops:
    if o=='BiasAdd': continue
    if o=='Relu': x=tf.nn.relu(x)
    elif o=='Relu6': x=tf.nn.relu6(x)
    elif o=='Prelu': raise Exception('prelu')
    else: raise Exception('unknown fused op '+o)
  return x
def build(x_in):
  cache={}
  def get(name):
    name=name.split(':')[0].lstrip('^')
    if name in cache: return cache[name]
    n=nodes[name]; op=n['op']; ins=[i for i in n.get('input',[]) if not i.startswith('^')]
    if op=='Placeholder': v=x_in
    elif op=='Const':
      if name in W: v=tf.constant(W[name])
      else:
        t=n['attr']['value']['tensor']; v=tf.constant(tf.make_ndarray(tf.make_tensor_proto(0)) if False else __import__('tensorflow').make_ndarray(__import__('google.protobuf.json_format',fromlist=['x']).ParseDict(t, tf.compat.v1.TensorProto())))
    elif op=='_FusedConv2D':
      x,k,b=[get(i) for i in ins[:3]]
      st=attr(n,'strides'); pad=attr(n,'padding')
      y=tf.nn.conv2d(x,k,st,pad,dilations=attr(n,'dilations'))
      ops=attr(n,'fused_ops',[]);
      if 'BiasAdd' in ops: y=tf.nn.bias_add(y,b)
      v=act(y,ops,n)
    elif op=='FusedDepthwiseConv2dNative':
      x,k,b=[get(i) for i in ins[:3]]
      y=tf.nn.depthwise_conv2d(x,k,attr(n,'strides'),attr(n,'padding'),dilations=attr(n,'dilations')[1:3])
      ops=attr(n,'fused_ops',[])
      if 'BiasAdd' in ops: y=tf.nn.bias_add(y,b)
      v=act(y,ops,n)
    elif op=='_FusedMatMul':
      a,bm,bias=[get(i) for i in ins[:3]]
      y=tf.linalg.matmul(a,bm,transpose_a=attr(n,'transpose_a',False),transpose_b=attr(n,'transpose_b',False))
      ops=attr(n,'fused_ops',[])
      if 'BiasAdd' in ops: y=tf.nn.bias_add(y,bias)
      v=act(y,ops,n)
    elif op=='AddV2': v=get(ins[0])+get(ins[1])
    elif op=='Mul': v=get(ins[0])*get(ins[1])
    elif op=='Sub': v=get(ins[0])-get(ins[1])
    elif op=='AvgPool': v=tf.nn.avg_pool2d(get(ins[0]),attr(n,'ksize'),attr(n,'strides'),attr(n,'padding'))
    elif op=='Squeeze': v=tf.squeeze(get(ins[0]),axis=attr(n,'squeeze_dims'))
    elif op=='Softmax': v=tf.nn.softmax(get(ins[0]))
    elif op=='Identity': v=tf.identity(get(ins[0]))
    else: raise Exception('op '+op)
    cache[name]=v; return v
  return get('Identity')
@tf.function(input_signature=[tf.TensorSpec([1,224,224,3],tf.float32,name='input')])
def f(x): return build(x)
cf=f.get_concrete_function()
c=tf.lite.TFLiteConverter.from_concrete_functions([cf],f)
c.optimizations=[tf.lite.Optimize.DEFAULT]
open(out,'wb').write(c.convert()); print('size',os.path.getsize(out))
