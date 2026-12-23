"""Export YOLOv8n to TensorFlow Lite and copy it into the app's assets folder.

Run on your PC (Python 3.10 or 3.11 recommended):
    pip install ultralytics tensorflow
    python tools/export_model.py
"""
import glob
import shutil
from pathlib import Path

from ultralytics import YOLO

model = YOLO("yolov8n.pt")
model.export(format="tflite", imgsz=640)          # also writes float16 and float32 files

found = glob.glob("yolov8n_saved_model/*float16.tflite")
if not found:
    raise SystemExit("float16 tflite not found - check the export output above")

dest = Path(__file__).resolve().parent.parent / "app/src/main/assets/yolov8n_float16.tflite"
shutil.copy(found[0], dest)
print("Copied to", dest)
