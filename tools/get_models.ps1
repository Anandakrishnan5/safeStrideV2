# Downloads the MiDaS depth model (66 MB). Run from the project root:  powershell -ExecutionPolicy Bypass -File tools\get_models.ps1
New-Item -ItemType Directory -Force app\src\main\assets | Out-Null
Invoke-WebRequest -Uri "https://github.com/isl-org/MiDaS/releases/download/v2_1/model_opt.tflite" -OutFile "app\src\main\assets\midas_small.tflite"
Get-Item app\src\main\assets\midas_small.tflite | Select-Object Name, Length
