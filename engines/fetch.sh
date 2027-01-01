#!/usr/bin/env bash
# Collects the converters that Convex carries, for the kind of Windows PC this runs on, into the folder
# named by $1. Only the build runs this. The finished app never downloads anything.
set -euo pipefail
OUT=$1; HERE=$(cd "$(dirname "$0")" && pwd)
LO=26.8.3; CAL=9.21.0; IM=7.1.2-39; PAN=3.15; SZ=2607; PY=3.13.11; FF=n9.1; DJ=3.5.29; HP=1.7.2
if [ "${RUNNER_ARCH:-X64}" = ARM64 ]; then
  LODIR=aarch64; LOARCH=aarch64; CALF=calibre-arm64-$CAL.msi; IMA=arm64; FFA=winarm64; SZA=arm64; PYA=arm64; WHEEL=win_arm64; HPA=aarch64
else
  LODIR=x86_64; LOARCH=x86-64; CALF=calibre-64bit-$CAL.msi; IMA=x64; FFA=win64; SZA=x64; PYA=amd64; WHEEL=win_amd64; HPA=x86_64
fi
T=$(mktemp -d); mkdir -p "$OUT"; OUT=$(cd "$OUT" && pwd); cd "$T"

release() { gh release download "$2" -R "$1" -p "$3"; } # repo, tag, file
known() { # file: stops the build if a download isn't the one that was checked before
  local want; want=$(grep " $1\$" "$HERE/checksums.txt" | cut -d' ' -f1 || true)
  local got; got=$(sha256sum "$1" | cut -d' ' -f1)
  if [ -z "$want" ]; then echo "::warning title=Not pinned::$got $1"; elif [ "$want" != "$got" ]; then echo "::error::$1 has changed: $got"; exit 1; fi
}
unmsi() { MSYS_NO_PATHCONV=1 msiexec.exe /a "$(cygpath -w "$PWD/$1")" /qn "TARGETDIR=$(cygpath -w "$PWD/$2")"; rm -f "$2"/*.msi; }

# GitHub only keeps the newest Calibre. Its own site keeps them all.
release kovidgoyal/calibre "v$CAL" "$CALF" || curl -sSfL --retry 4 -O "https://download.calibre-ebook.com/$CAL/$CALF"; known "$CALF"
release ImageMagick/ImageMagick "$IM" "ImageMagick-$IM-portable-Q16-HDRI-$IMA.7z"; known "ImageMagick-$IM-portable-Q16-HDRI-$IMA.7z"
release jgm/pandoc "$PAN" "pandoc-$PAN-windows-x86_64.zip"; known "pandoc-$PAN-windows-x86_64.zip"
release ip7z/7zip "${SZ:0:2}.${SZ:2}" "7z$SZ-$SZA.exe"; known "7z$SZ-$SZA.exe"
release BtbN/FFmpeg-Builds latest "ffmpeg-$FF-latest-$FFA-gpl-shared-${FF#n}.zip"
curl -sSfL --retry 4 -o office.msi "https://download.documentfoundation.org/libreoffice/stable/$LO/win/$LODIR/LibreOffice_${LO}_Win_$LOARCH.msi"
mv office.msi "LibreOffice_${LO}_Win_$LOARCH.msi"; known "LibreOffice_${LO}_Win_$LOARCH.msi"
curl -sSfL --retry 4 -O "https://www.python.org/ftp/python/$PY/python-$PY-embed-$PYA.zip"; known "python-$PY-embed-$PYA.zip"

EX=$(curl -sSfL --retry 4 https://exiftool.org/ver.txt); curl -sSfL --retry 4 -o "exiftool-${EX}_64.zip" "https://sourceforge.net/projects/exiftool/files/exiftool-${EX}_64.zip/download"; known "exiftool-${EX}_64.zip"
JXL=$(gh release view -R libjxl/libjxl --json tagName -q .tagName); gh release view "$JXL" -R libjxl/libjxl --json assets -q '.assets[].name' | grep -i win || true
release libjxl/libjxl "$JXL" "jxl-x64-windows-static.zip"; mv jxl-x64-windows-static.zip "jxl-$JXL-x64-windows-static.zip"; known "jxl-$JXL-x64-windows-static.zip"

release danielgatis/rembg v0.0.0 BiRefNet-general-bb_swin_v1_tiny-epoch_232.onnx; known BiRefNet-general-bb_swin_v1_tiny-epoch_232.onnx
for l in eng fra deu spa ita por nld; do curl -sSfL --retry 4 -O "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/4.1.0/$l.traineddata"; known "$l.traineddata"; done

release quietvoid/hdr10plus_tool "$HP" "hdr10plus_tool-$HP-$HPA-pc-windows-msvc.zip"; known "hdr10plus_tool-$HP-$HPA-pc-windows-msvc.zip"
DJF="DjVuLibre-${DJ}_DjView-4.12_Setup.exe"; curl -sSfL --retry 4 -o "$DJF" "https://sourceforge.net/projects/djvu/files/DjVuLibre_Windows/$DJ%2B4.12/$DJF/download"; known "$DJF"

echo "Unpacking"
mkdir -p "$OUT/hdr"; 7z e -y -r -o"$OUT/hdr" "hdr10plus_tool-$HP-$HPA-pc-windows-msvc.zip" hdr10plus_tool.exe >/dev/null; [ -f "$OUT/hdr/hdr10plus_tool.exe" ]
7z x -y -odj "$DJF" >/dev/null; D=$(dirname "$(find dj -name ddjvu.exe -print -quit)"); mkdir -p "$OUT/djvu"; cp "$D/ddjvu.exe" "$D"/lib*.dll "$OUT/djvu/"; cp "$D"/COPYING* "$OUT/djvu/" 2>/dev/null || true; ls "$D" | tr '\n' ' '
7z x -y -omagick "ImageMagick-$IM-portable-Q16-HDRI-$IMA.7z" >/dev/null; mkdir -p "$OUT/magick" "$OUT/jxl" "$OUT/exiftool"; cp magick/magick.exe magick/*.xml magick/*.txt magick/*.icc "$OUT/magick/" 2>/dev/null || true; [ -f "$OUT/magick/magick.exe" ]
7z x -y -ojx jxl-*.zip >/dev/null; for x in cjxl.exe djxl.exe; do cp "$(find jx -name $x -print -quit)" "$OUT/jxl/"; done
7z x -y -oex exiftool-*.zip >/dev/null; cp -r ex/*/exiftool_files "$OUT/exiftool/"; cp "$(find ex -iname 'exiftool*.exe' -print -quit)" "$OUT/exiftool/exiftool.exe"
7z x -y -osz "7z$SZ-$SZA.exe" >/dev/null; mkdir -p "$OUT/sevenzip"; cp sz/7z.exe sz/7z.dll sz/License.txt "$OUT/sevenzip/"
7z e -y -r -opan "pandoc-$PAN-windows-x86_64.zip" pandoc.exe COPYRIGHT.txt >/dev/null; mkdir -p "$OUT/pandoc"; cp pan/* "$OUT/pandoc/"
7z x -y -off ffmpeg-*.zip >/dev/null; mkdir -p "$OUT/ffmpeg"; cp ff/*/bin/*.dll ff/*/bin/ffmpeg.exe ff/*/bin/ffprobe.exe ff/*/LICENSE.txt "$OUT/ffmpeg/"
unmsi "$CALF" cal; C=$(dirname "$(find cal -name ebook-convert.exe -print -quit)"); cp -r "$C" "$OUT/calibre"
unmsi "LibreOffice_${LO}_Win_$LOARCH.msi" lo; L=$(dirname "$(dirname "$(find lo -name soffice.com -print -quit)")")
mkdir -p "$OUT/office"; for d in program share presets; do [ -d "$L/$d" ] && cp -r "$L/$d" "$OUT/office/"; done
cp "$L"/LICENSE* "$L"/license* "$L"/NOTICE "$OUT/office/" 2>/dev/null || true
F=$(find lo -type d -name Fonts -print -quit); [ -n "$F" ] && mkdir -p "$OUT/office/share/fonts/truetype" && cp "$F"/* "$OUT/office/share/fonts/truetype/"
rm -rf "$OUT/office/share/gallery" "$OUT/office/share/template" "$OUT/office/share/wizards" "$OUT/office/share/extensions"
# Its own window's languages, pictures and scripts, none of which are ever seen here.
rm -rf "$OUT"/office/program/resource "$OUT"/office/program/python-core-* "$OUT"/office/program/wizards "$OUT"/office/program/opencl "$OUT"/office/share/Scripts "$OUT"/office/share/tipoftheday
find "$OUT/office/share/config" -name 'images_*.zip' ! -name 'images_colibre.zip' -delete
mkdir -p "$OUT/python"; 7z x -y -o"$OUT/python" "python-$PY-embed-$PYA.zip" >/dev/null
printf 'python313.zip\r\n.\r\nlib\r\n' > "$OUT/python/python313._pth"
# The reader for engineering models isn't made for ARM.
if [ "$PYA" = arm64 ]; then grep -v '^cascadio' "$HERE/requirements.txt" > "$T/wanted.txt"; else cp "$HERE/requirements.txt" "$T/wanted.txt"; fi
python -m pip install -q --no-deps --only-binary=:all: --platform "$WHEEL" --python-version 3.13 --implementation cp --abi cp313 --abi abi3 --abi none \
  --target "$OUT/python/lib" -r "$T/wanted.txt"
cp "$HERE/helper.py" "$HERE/book.py" "$OUT/python/"; mv BiRefNet-*.onnx "$OUT/python/cutout.onnx"; mkdir -p "$OUT/python/tessdata"; mv ./*.traineddata "$OUT/python/tessdata/"
# Pieces of Windows that programs expect, but that a new PC doesn't have. Each converter gets its own copy.
VS=$("/c/Program Files (x86)/Microsoft Visual Studio/Installer/vswhere.exe" -latest -products '*' -property installationPath)
runtime() { # x64 or arm64, folder
  local from; from=$(ls -d "$(cygpath "$VS")"/VC/Redist/MSVC/*/"$1" | sort -V | tail -1)
  for f in "$from"/Microsoft.VC*.CRT/*.dll "$from"/Microsoft.VC*.O[Pp][Ee][Nn]MP/*.dll; do if [ -e "$f" ] && [ ! -e "$2/$(basename "$f")" ]; then cp "$f" "$2/"; fi; done
}
N=x64; [ "${RUNNER_ARCH:-X64}" = ARM64 ] && N=arm64
for d in office/program ffmpeg magick sevenzip python calibre calibre/app/bin hdr; do [ -d "$OUT/$d" ] && runtime $N "$OUT/$d"; done
for d in pandoc jxl exiftool djvu; do runtime x64 "$OUT/$d"; done
[ -f "$OUT/magick/vcomp140.dll" ]  # Without it no picture would open, and only on a new PC.
find "$OUT/python/lib" -type d \( -name tests -o -name test -o -name __pycache__ \) -prune -exec rm -rf {} +
rm -rf "$T"
du -sm "$OUT"/*
