# sh gridov.sh in.png out.png "y1 y2 ..."   screenshot + red 12-col bands + green row lines + 8 px unit (headless Chrome)
IN=$(cd "$(dirname "$1")" && pwd)/$(basename "$1"); H=/tmp/gridov_$$.html
{ echo "<html><body style='margin:0;width:1920px;height:720px;position:relative;background:url(file://$IN)'>"
  echo "<div style='position:absolute;inset:0;background:repeating-linear-gradient(to bottom,rgba(45,191,160,.22) 0 1px,transparent 1px 8px)'></div>"
  for c in $(seq 0 11); do x=$((32+c*156)); echo "<div style='position:absolute;top:0;bottom:0;left:${x}px;width:140px;box-sizing:border-box;background:rgba(229,55,46,.13);border-left:1px solid rgba(229,55,46,.6);border-right:1px solid rgba(229,55,46,.6);font:600 16px sans-serif;color:#E5372E;padding:4px'>$((c+1))</div>"; done
  for y in $3; do echo "<div style='position:absolute;left:0;right:0;top:${y}px;height:1px;background:rgba(45,191,160,.9)'></div>"; done
  echo "</body></html>"; } > $H
"/Applications/Google Chrome.app/Contents/MacOS/Google Chrome" --headless --disable-gpu --allow-file-access-from-files --hide-scrollbars --window-size=1920,720 --screenshot="$2" "file://$H" 2>/dev/null
rm -f $H
