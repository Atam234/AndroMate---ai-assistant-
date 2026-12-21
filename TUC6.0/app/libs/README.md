# app/libs

`sherpa-onnx-2.0.4-slim.aar` is the official sherpa-onnx Android release AAR (Apache 2.0,
https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.4, `sherpa-onnx-2.0.4.aar`, sha256
`1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc`) with only what TUC uses:
`classes.jar`, and `libsherpa-onnx-jni.so` plus `libonnxruntime.so` for `arm64-v8a` and
`armeabi-v7a`. Nothing was rebuilt or changed. To make it again:

```bash
curl -LO https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar
mkdir full slim && (cd full && unzip -q ../sherpa-onnx-2.0.4.aar)
cp full/AndroidManifest.xml full/R.txt full/proguard.txt full/classes.jar slim/
for a in arm64-v8a armeabi-v7a; do mkdir -p slim/jni/$a; cp full/jni/$a/libonnxruntime.so full/jni/$a/libsherpa-onnx-jni.so slim/jni/$a/; done
(cd slim && zip -q -r -9 -X ../sherpa-onnx-2.0.4-slim.aar .)
```

The keyword model in `src/main/assets/kws/` is the int8 copy of
`sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01` (Apache 2.0, from the sherpa-onnx
`kws-models` release); `vocab.txt` is its `bpe.model` written out as "piece, log-probability".
