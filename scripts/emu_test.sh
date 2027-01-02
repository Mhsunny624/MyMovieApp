#!/usr/bin/env bash
OUT=emu-out; mkdir -p $OUT
PKG=com.mymovieapp.app
APK=$(ls app/build/outputs/apk/debug/*.apk | head -1)
log(){ echo "$*" | tee -a $OUT/report.txt; }
shot(){ adb exec-out screencap -p > "$OUT/$1.png"; }
tap(){
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1; cp /tmp/ui.xml $OUT/ui_last.xml 2>/dev/null
  xy=$(python3 - "$1" <<'P'
import sys,re
import xml.etree.ElementTree as ET
t=sys.argv[1].lower()
try: root=ET.parse('/tmp/ui.xml').getroot()
except Exception: sys.exit()
for n in root.iter('node'):
    tx=(n.get('text','') or n.get('content-desc','')).strip().lower()
    if tx==t or (t=='picture' and tx.startswith('picture')):
        m=re.findall(r'\d+',n.get('bounds'))
        if len(m)==4: print((int(m[0])+int(m[2]))//2,(int(m[1])+int(m[3]))//2); break
P
)
  if [ -n "$xy" ]; then adb shell input tap $xy; log "tapped '$1'"; sleep 2; return 0; fi
  log "NOT FOUND: '$1'"; cp /tmp/ui.xml "$OUT/ui_missing_$(echo $1|tr -d ' ').xml" 2>/dev/null; return 1
}
log "== install =="
adb install -r "$APK" 2>&1 | tee -a $OUT/report.txt
adb push testvid/Sample.Show.S01E01.mp4 /sdcard/Movies/ >/dev/null 2>&1
adb shell pm grant $PKG android.permission.READ_MEDIA_VIDEO 2>/dev/null
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null
adb logcat -c
adb shell monkey -p $PKG -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 10
tap "Allow"; tap "Skip"; sleep 2
log "== play =="
ls -l testvid >> $OUT/report.txt
adb shell "run-as $PKG sh -c 'mkdir -p cache/updates; cat > cache/updates/Sample.Show.S01E01.mp4'" < testvid/Sample.Show.S01E01.mp4 >> $OUT/report.txt 2>&1
adb shell "run-as $PKG ls -l cache/updates" >> $OUT/report.txt 2>&1
adb shell am start -n $PKG/.MainActivity -a android.intent.action.VIEW -d "content://$PKG.fileprovider/updates/Sample.Show.S01E01.mp4" -t video/mp4 >> $OUT/report.txt 2>&1
sleep 10; tap "Got it"; sleep 8; shot p_00_playing
adb shell input tap 1200 540; sleep 1; shot p_01_controls
opendd(){ for k in 1 2 3; do tap "Picture" && return 0; adb shell input tap 1200 540; sleep 1; done; return 1; }
for P in Normal "Dark room" Vivid; do
  n=$(echo $P|tr -d ' ')
  opendd
  tap "$P"
  sleep 3; adb shell input tap 1200 540; sleep 12; adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml $OUT/ui_after_$n.xml >/dev/null 2>&1
  sleep 1; shot "p_preset_$n"
done
adb logcat -d > $OUT/logcat.txt
grep -E "PICFILTER" $OUT/logcat.txt | tee -a $OUT/report.txt; grep -iE "vlc|adjust|videofilter|mediacodec|avcodec" $OUT/logcat.txt | tail -60 > $OUT/vlc_lines.txt
pip install pillow >/dev/null 2>&1
python3 - <<'P' | tee -a $OUT/report.txt
import glob,os
from PIL import Image
for f in sorted(glob.glob('emu-out/p_*.png')):
    im=Image.open(f).convert('RGB'); w,h=im.size
    out=[]
    for name,(x0,x1) in (('left',(.18,.30)),('right',(.66,.78))):
        c=im.crop((int(w*x0),int(h*.30),int(w*x1),int(h*.60))).resize((20,20))
        px=list(c.getdata()); n=len(px)
        out.append('%s=(%.0f,%.0f,%.0f)'%(name,sum(p[0] for p in px)/n,sum(p[1] for p in px)/n,sum(p[2] for p in px)/n))
    print(os.path.basename(f),' '.join(out))
P
echo "== done =="
exit 0
