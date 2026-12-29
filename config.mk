VERSION = 2.0.1
VERCODE = 4

SDK    ?= $(or $(ANDROID_HOME),$(HOME)/Android/Sdk)
BT      = $(SDK)/build-tools/36.0.0
JAR     = $(SDK)/platforms/android-36/android.jar
MIN     = 30
TARGET  = 36

# signing: a throwaway key is generated unless you point KS at your own
KS     ?= $(HOME)/.config/dumbcam/debug.keystore
KSPASS ?= pass:android
