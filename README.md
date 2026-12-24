# Recognition models of Kapamilya Serena Guide

Downloaded once by the app and run only on the phone. Do not delete or rewrite this branch: installed apps read from its commits.

| File | What it is | Source and licence |
|---|---|---|
| guide-detector.onnx | people, vehicles, furniture and other objects | D-FINE nano, trained on COCO (ustc-community/dfine-nano-coco), Apache License 2.0 |
| guide-scene.onnx | stairs, doors, walls, road, pavement ... (8-bit) | EoMT small, COCO panoptic (tue-mps/coco_panoptic_eomt_small_640_2x), MIT License, on DINOv2 (Apache License 2.0) |
| guide-text-find.onnx, guide-text-read.onnx, guide-letters.csv | finds and reads writing | PP-OCRv6 small (PaddlePaddle), Apache License 2.0 |

COCO annotations: CC BY 4.0, COCO Consortium.
