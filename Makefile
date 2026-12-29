# dumbcam: no gradle, no dependencies
include config.mk

APK  = dumbcam.apk
SRC  = DumbCam.java config.java
RES  = res/drawable/icon.xml res/drawable/mark.xml res/drawable-nodpi/egg.webp
MAXB = 32768

all: $(APK)

config.java:
	cp config.def.java $@

$(KS):
	mkdir -p $(@D)
	keytool -genkeypair -keystore $@ -storepass android -alias key \
		-keyalg EC -groupname secp256r1 -validity 10000 -dname CN=dumbcam

$(APK): AndroidManifest.xml config.mk Makefile r8.pro $(SRC) $(RES) | $(KS)
	rm -rf build && mkdir -p build/classes
	$(BT)/aapt2 compile --dir res -o build/res.zip
	$(BT)/aapt2 link -o build/unsigned.apk -I $(JAR) --manifest AndroidManifest.xml \
		--min-sdk-version $(MIN) --target-sdk-version $(TARGET) \
		--version-code $(VERCODE) --version-name $(VERSION) build/res.zip
	javac --release 8 -g:none -Xlint:all,-options,-auxiliaryclass -Werror -cp $(JAR) -d build/classes $(SRC)
	java -cp $(BT)/lib/d8.jar com.android.tools.r8.R8 --release --min-api $(MIN) --lib $(JAR) \
		--pg-conf r8.pro --output build build/classes/com/omsingh/dumbcam/*.class
	zip -qj9X build/unsigned.apk build/classes.dex
	$(BT)/zipalign -f 4 build/unsigned.apk build/aligned.apk
	$(BT)/apksigner sign --ks $(KS) --ks-pass $(KSPASS) --out $@ \
		--v1-signing-enabled false --v2-signing-enabled true \
		--v3-signing-enabled false --v4-signing-enabled false build/aligned.apk

# size budget
check: $(APK)
	@n=$$(wc -c < $(APK)); echo "$(APK): $$n bytes (budget $(MAXB))"; test $$n -le $(MAXB)

install: $(APK)
	adb install -r $(APK)

run: install
	adb shell am start -n com.omsingh.dumbcam/.DumbCam

# release artefacts; pass KS= and KSPASS= for your own key
dist: check
	sha256sum $(APK) > $(APK).sha256

bench: install
	./bench.sh

uninstall:
	adb uninstall com.omsingh.dumbcam

clean:
	rm -rf build $(APK) $(APK).sha256

.PHONY: all check dist install run bench uninstall clean
