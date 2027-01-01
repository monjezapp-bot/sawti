#!/bin/sh
# Downloads the offline Arabic model (Vosk, Apache 2.0) into app/src/main/assets/model-ar
set -e
cd "$(dirname "$0")/.."
mkdir -p app/src/main/assets
cd app/src/main/assets
if [ -d model-ar ]; then echo "model-ar already there"; exit 0; fi
curl -L -o model.zip https://alphacephei.com/vosk/models/vosk-model-small-ar-0.3.zip
unzip -q model.zip
mv vosk-model-small-ar-0.3 model-ar
rm model.zip
printf 'sawti-ar-0.3\n' > model-ar/uuid
echo "done: $(du -sh model-ar)"
