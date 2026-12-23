#!/bin/sh
# Downloads the MiDaS depth model (66 MB) used to detect walls and unknown objects.
mkdir -p app/src/main/assets
curl -L -o app/src/main/assets/midas_small.tflite https://github.com/isl-org/MiDaS/releases/download/v2_1/model_opt.tflite
ls -la app/src/main/assets/midas_small.tflite
