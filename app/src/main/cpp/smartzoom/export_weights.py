"""Writes smart_zoom.weights from smart_zoom.onnx: weights, then bias, of every convolution in the order of LAYERS in
smart_zoom.cpp, as little-endian half floats. Usage: export_weights.py smart_zoom.onnx smart_zoom.weights"""
import sys

import numpy
import onnx
from onnx import numpy_helper

graph = onnx.load(sys.argv[1]).graph
values = {tensor.name: numpy_helper.to_array(tensor) for tensor in graph.initializer}
stored = {node.output[0]: node.input[0] for node in graph.node if node.op_type == "Cast"}
convolutions = [node for node in graph.node if node.op_type == "Conv"]
# The graph lists the level at 1/16 before the smaller one that is added to it; the engine needs the smaller one first.
at = next(i for i, node in enumerate(convolutions) if values[stored[node.input[1]]].shape == (64, 112, 1, 1))
convolutions[at], convolutions[at + 1] = convolutions[at + 1], convolutions[at]
with open(sys.argv[2], "wb") as file:
    for node in convolutions:
        for name in node.input[1:]:
            file.write(values[stored.get(name, name)].astype("<f2").tobytes())
