#!/bin/sh
# Cold start, shot latency and memory on the connected phone (screen unlocked).
# Uses the app's current settings and deletes the photos it takes.
# usage: ./bench.sh [runs]
set -eu
n=${1:-10}
pkg=com.omsingh.dumbcam
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

# median and worst of a column of numbers
stat() { sort -n "$1" | awk '{a[NR] = $1} END {
	if (!NR) exit 1
	printf "median %d  max %d  (n=%d)\n", a[int((NR + 1) / 2)], a[NR], NR }'; }

# wait up to 5 s for a log line matching $1
await() {
	i=0
	until adb logcat -d | grep -m1 -E "$1"; do
		i=$((i + 1))
		[ $i -lt 50 ] || { echo "timeout: $1" >&2; return 1; }
		sleep 0.1
	done
}

adb shell pm grant $pkg android.permission.CAMERA
i=0
while [ $i -lt "$n" ]; do
	adb shell am force-stop $pkg
	sleep 1
	adb logcat -c
	adb shell am start -W -n $pkg/.DumbCam | tr -d '\r' |
		awk '/^TotalTime/ {print $2}' >>"$tmp/window"
	await "Fully drawn $pkg" | sed 's/.*: +//' |
		awk -F's' '{ sub(/m$/, "", $(NF - 1)); print (NF > 2 ? $1 * 1000 + $2 : $1 + 0) }' \
		>>"$tmp/live"
	i=$((i + 1))
done

sleep 2
i=0
while [ $i -lt "$n" ]; do
	adb logcat -c
	adb shell input keyevent KEYCODE_CAMERA
	line=$(await 'dumbcam *: NOTE_')
	echo "$line" | sed 's/.* KB  \([0-9]*\) ms.*/\1/' >>"$tmp/shot"
	echo "$line" | sed 's/.*  \([0-9]*\) KB.*/\1/' >>"$tmp/kb"
	res=$(echo "$line" | sed 's/.*jpg \([^ ]*\) .*/\1/')
	name=$(echo "$line" | sed 's/.*: \(NOTE_[^ ]*\) .*/\1/')
	adb shell rm "/sdcard/Pictures/DumbCam/$name"
	sleep 0.5
	i=$((i + 1))
done

echo "device       $(adb shell getprop ro.product.model | tr -d '\r'), Android $(adb shell getprop ro.build.version.release | tr -d '\r')"
echo "picture      $res"
printf 'window ms    '; stat "$tmp/window"
printf 'camera ms    '; stat "$tmp/live"
printf 'shot ms      '; stat "$tmp/shot"
printf 'photo KB     '; stat "$tmp/kb"
echo "PSS KB       $(adb shell dumpsys meminfo $pkg | awk '/TOTAL PSS/ {print $3}')"
