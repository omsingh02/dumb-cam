package com.omsingh.dumbcam;

/* User configuration, like config.h: edit config.java and run make. */
final class Config {
	/* JPEG widths to cycle through; the nearest 4:3 size the camera has is used */
	static final int[] SIZES = {1280, 1600, 2560};
	/* passed to the camera as is; vendor encoders read it loosely */
	static final int QUALITY = 60;
	static final int FOCUS_MS = 3000; /* how long a tapped focus holds */
	static final String DIR = "Pictures/DumbCam";
}
