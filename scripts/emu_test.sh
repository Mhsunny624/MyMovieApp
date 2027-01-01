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
    if t in (n.get('text','')+' '+n.get('content-desc','')).lower():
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
adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Movies/Sample.Show.S01E01.mp4 >/dev/null 2>&1; sleep 5
VID=$(adb shell content query --uri content://media/external/video/media --projection _id:_display_name | grep Sample.Show.S01E01 | head -1 | sed -E 's/.*_id=([0-9]+).*/\1/')
log "media id: $VID"
adb shell am start -n $PKG/.MainActivity -a android.intent.action.VIEW -d "content://media/external/video/media/$VID" -t video/mp4 >> $OUT/report.txt 2>&1
sleep 12; shot p_00_playing
adb shell input tap 540 1000; sleep 1; shot p_01_controls
for P in Vivid Cinema "Dark room" Lively Normal; do
  n=$(echo $P|tr -d ' ')
  adb shell input tap 540 1000; sleep 1
  tap "Picture" || { adb shell input tap 540 1000; sleep 1; tap "Picture"; }
  tap "$P"
  sleep 9; shot "p_preset_$n"
done
adb logcat -d > $OUT/logcat.txt
grep -iE "vlc|adjust|videofilter|mediacodec|avcodec" $OUT/logcat.txt | tail -60 > $OUT/vlc_lines.txt
pip install pillow >/dev/null 2>&1
python3 - <<'P' | tee -a $OUT/report.txt
import glob,os,colorsys
from PIL import Image
for f in sorted(glob.glob('emu-out/p_*.png')):
    im=Image.open(f).convert('RGB'); w,h=im.size
    c=im.crop((int(w*.1),int(h*.3),int(w*.9),int(h*.55))).resize((60,40))
    px=list(c.getdata()); n=len(px)
    s=sum(colorsys.rgb_to_hsv(p[0]/255,p[1]/255,p[2]/255)[1] for p in px)/n
    v=sum(sum(p) for p in px)/n/3
    print(os.path.basename(f),'sat=%.3f bright=%.1f'%(s,v))
P
echo "== done =="
exit 0
