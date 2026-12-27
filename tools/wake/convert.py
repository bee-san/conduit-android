#!/usr/bin/env python3
"""Makes app/src/main/assets/wake from sherpa-onnx's English keyword spotting model.

ONNX Runtime is 22 MB per architecture, LiteRT 4 MB, so the wake phrase runs on LiteRT. This rebuilds the model's
ONNX graphs in TensorFlow for one listener at a time, stores the weights in 8 bits and checks the result against
ONNX Runtime. Nothing is trained.

    python3.12 -m venv venv && venv/bin/pip install tensorflow-cpu==2.22.1 onnx onnxruntime sentencepiece
    curl -L https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2 | tar xj
    venv/bin/python tools/wake/convert.py sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01 app/src/main/assets/wake
"""
import pathlib
import sys

import numpy as np
import onnx
import onnxruntime as ort
import sentencepiece
import tensorflow as tf
from onnx import helper, numpy_helper

NAME = "{}-epoch-12-avg-2-chunk-16-left-64.onnx"
SIMPLE = {
    "Add": tf.add, "Sub": tf.subtract, "Mul": tf.multiply, "Div": tf.divide, "Pow": tf.pow, "Max": tf.maximum,
    "Equal": tf.equal, "LessOrEqual": tf.less_equal, "GreaterOrEqual": tf.greater_equal, "MatMul": tf.matmul,
    "Where": tf.where, "Exp": tf.exp, "Log": tf.math.log, "Sigmoid": tf.sigmoid, "Tanh": tf.tanh, "Abs": tf.abs,
    "Neg": tf.negative, "Relu": tf.nn.relu,
}
TYPES = {onnx.TensorProto.FLOAT: tf.float32, onnx.TensorProto.INT64: tf.int32, onnx.TensorProto.BOOL: tf.bool}


def shapes(graph):
    """The inputs' shapes, for a batch of one."""
    return {i.name: [d.dim_value or 1 for d in i.type.tensor_type.shape.dim] for i in graph.input}


def example(graph, seed):
    """Random input for ONNX Runtime."""
    random = np.random.default_rng(seed)
    return {
        i.name: random.normal(size=shapes(graph)[i.name]).astype("float32")
        if i.type.tensor_type.elem_type == onnx.TensorProto.FLOAT
        else np.full(shapes(graph)[i.name], 32 * seed, dtype="int64")
        for i in graph.input
    }


def fold(model):
    """Every value of the graph that depends only on shapes and constants, and the shape of all others."""
    graph, changing, fixed = model.graph, set(shapes(model.graph)), []
    for node in graph.node:
        if node.op_type != "Shape" and changing.intersection(node.input):
            changing.update(node.output)
        else:
            fixed += node.output
    everything = onnx.ModelProto()
    everything.CopyFrom(model)
    known = {o.name for o in graph.output}
    everything.graph.output.extend(onnx.ValueInfoProto(name=o) for n in graph.node for o in n.output if o not in known)
    options = ort.SessionOptions()
    options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_DISABLE_ALL
    session = ort.InferenceSession(everything.SerializeToString(), options)
    values = dict(zip((o.name for o in session.get_outputs()), session.run(None, example(graph, 1))))
    constants = {i.name: numpy_helper.to_array(i) for i in graph.initializer}
    constants.update((name, values[name]) for name in fixed)
    return constants, {name: value.shape for name, value in values.items()}


def rebuild(model):
    """The graph as a TensorFlow function with the same inputs and outputs, in the same order."""
    graph, (constants, sizes) = model.graph, fold(model)

    def run(*inputs):
        values = dict(zip(shapes(graph), inputs))

        def get(name):
            if name in values:
                return values[name]
            value = constants[name]
            return tf.constant(np.clip(value, -2**31, 2**31 - 1).astype("int32") if value.dtype == np.int64 else value)

        for node in graph.node:
            output = node.output[0]
            if output in constants or 0 in sizes[output]:
                continue
            args = [i for i in node.input if i in constants or i in values]
            values[output] = apply(node, args, get, constants)
        return {f"output{i:02}": values[o.name] for i, o in enumerate(graph.output)}

    return tf.function(run, input_signature=[
        tf.TensorSpec(shapes(graph)[i.name], TYPES[i.type.tensor_type.elem_type], name=f"input{n:02}")
        for n, i in enumerate(graph.input)
    ])


def apply(node, args, get, constants):
    kind = node.op_type
    options = {a.name: helper.get_attribute_value(a) for a in node.attribute}
    if kind in SIMPLE:
        return SIMPLE[kind](*map(get, args))
    x, rest = get(args[0]), [constants.get(a) for a in args[1:]]
    if kind == "Gemm":
        return tf.matmul(x, get(args[1]), transpose_b=bool(options.get("transB"))) + get(args[2])
    if kind == "Slice":
        start, end, axes, steps = rest if len(rest) == 4 else (*rest, np.ones_like(rest[0]))
        part = [slice(None)] * len(x.shape)
        for a, b, axis, step in zip(start, end, axes, steps):
            first, last, _ = slice(int(a), int(b), int(step)).indices(x.shape[axis])
            part[axis] = slice(first, None if last < 0 else last, int(step))
        return x[tuple(part)]
    if kind == "Concat":
        return tf.concat([get(a) for a in args if 0 not in get(a).shape], options["axis"])
    if kind == "Reshape":
        return tf.reshape(x, [int(d) if d else x.shape[i] for i, d in enumerate(rest[0])])
    if kind == "Transpose":
        return tf.transpose(x, options["perm"])
    if kind == "Cast":
        return tf.cast(x, TYPES[options["to"]])
    if kind == "Clip":
        return tf.maximum(x, get(args[1]))
    if kind == "Unsqueeze":
        for axis in sorted(rest[0]):
            x = tf.expand_dims(x, int(axis))
        return x
    if kind == "Squeeze":
        return tf.squeeze(x, [int(axis) for axis in rest[0]])
    if kind == "Expand":
        return tf.broadcast_to(x, np.broadcast_shapes(tuple(x.shape), tuple(map(int, rest[0]))))
    if kind == "ReduceMean":
        return tf.reduce_mean(x, options["axes"], keepdims=bool(options.get("keepdims", 1)))
    if kind == "ReduceSum":
        return tf.reduce_sum(x, [int(a) for a in rest[0]], keepdims=bool(options.get("keepdims", 1)))
    if kind == "Softmax":
        return tf.nn.softmax(x, options.get("axis", -1))
    if kind == "Gather":
        return tf.gather(get(args[0]), get(args[1]), axis=options.get("axis", 0))
    if kind == "GatherElements" and options["axis"] % len(x.shape) == len(x.shape) - 1:
        return tf.gather(x, get(args[1]), axis=-1, batch_dims=len(x.shape) - 1)
    if kind == "Conv":
        return convolve(x, rest, options)
    raise NotImplementedError(kind)


def convolve(x, weights, options):
    kernel, flat = weights[0], weights[0].ndim == 3
    pads, strides, groups = options.get("pads"), list(options.get("strides", [1, 1])), options.get("group", 1)
    if flat:  # One dimension: the same with a height of one.
        x, kernel = x[:, :, None], kernel[:, :, None]
        pads, strides = pads and [0, pads[0], 0, pads[1]], [1, strides[0]]
    x = tf.transpose(x, [0, 2, 3, 1])
    if pads and any(pads):
        x = tf.pad(x, [[0, 0], [pads[0], pads[2]], [pads[1], pads[3]], [0, 0]])
    if groups == kernel.shape[0]:
        x = tf.nn.depthwise_conv2d(x, kernel.transpose(2, 3, 0, 1), [1, *strides, 1], "VALID")
    else:
        parts = zip(tf.split(x, groups, 3), np.split(kernel, groups))
        x = tf.concat([tf.nn.conv2d(p, k.transpose(2, 3, 1, 0), strides, "VALID") for p, k in parts], 3)
    x = tf.transpose(x + weights[1] if len(weights) > 1 else x, [0, 3, 1, 2])
    return x[:, :, 0] if flat else x


def convert(function, target):
    converter = tf.lite.TFLiteConverter.from_concrete_functions([function.get_concrete_function()])
    converter.optimizations = [tf.lite.Optimize.DEFAULT]
    target.write_bytes(converter.convert())
    print(target, target.stat().st_size, "bytes")
    interpreter = tf.lite.Interpreter(str(target))
    interpreter.allocate_tensors()
    return interpreter


def run(interpreter, inputs):
    """By position, as the app does it."""
    for detail, value in zip(interpreter.get_input_details(), inputs):
        interpreter.set_tensor(detail["index"], value.astype(detail["dtype"]))
    interpreter.invoke()
    return [interpreter.get_tensor(o["index"]) for o in interpreter.get_output_details()]


def check(name, expected, found, most):
    for number, (a, b) in enumerate(zip(expected, found, strict=True)):
        assert a.shape == b.shape, (name, number, a.shape, b.shape)
        error = np.abs(a - b).mean() / max(np.abs(a).mean(), 1e-6)
        assert error < most, (name, number, error)
    print(name, "matches ONNX Runtime")


def main(source, target):
    target.mkdir(parents=True, exist_ok=True)
    models = {part: onnx.load(source / NAME.format(part)) for part in ("encoder", "decoder", "joiner")}
    sessions = {part: ort.InferenceSession(source / NAME.format(part)) for part in models}

    encoder = rebuild(models["encoder"])
    inputs = example(models["encoder"].graph, 2)
    expected = sessions["encoder"].run(None, inputs)
    exact = encoder(*(tf.constant(v.astype("int32") if v.dtype == np.int64 else v) for v in inputs.values()))
    check("encoder before rounding", expected, [exact[k].numpy() for k in sorted(exact)], 1e-4)
    check("encoder", expected, run(convert(encoder, target / "encoder.tflite"), inputs.values()), 0.2)

    # The two small parts always run together: the sound of one moment and the last two tokens in, scores out.
    decoder, joiner = rebuild(models["decoder"]), rebuild(models["joiner"])
    size = shapes(models["joiner"].graph)["encoder_out"][1]

    @tf.function(input_signature=[tf.TensorSpec([1, size], tf.float32, "input00"), tf.TensorSpec([1, 2], tf.int32, "input01")])
    def both(moment, tokens):
        return {"output00": joiner(moment, decoder(tokens)["output00"])["output00"]}

    moment, tokens = expected[0][:, 0], np.array([[-1, 0]])
    known = sessions["decoder"].run(None, {"y": tokens.astype(sessions["decoder"].get_inputs()[0].type[7:-1])})[0]
    scores = sessions["joiner"].run(None, {"encoder_out": moment, "decoder_out": known})
    check("joiner", scores, run(convert(both, target / "joiner.tflite"), [moment, tokens]), 0.1)

    pieces = sentencepiece.SentencePieceProcessor(str(source / "bpe.model"))
    lines = [f"{pieces.id_to_piece(i)}\t{pieces.get_score(i):g}\n" for i in range(pieces.get_piece_size())]
    (target / "tokens.txt").write_text("".join(lines), encoding="utf-8")
    listed = [line.split()[0] for line in (source / "tokens.txt").read_text(encoding="utf-8").splitlines()]
    assert [line.split("\t")[0] for line in lines[3:]] == listed[3:], "the model's two token lists differ"


if __name__ == "__main__":
    main(pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2]))
