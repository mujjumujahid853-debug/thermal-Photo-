# Thermal Photo Pro

A dedicated Android photo-printing app built specifically for maximum detail, sharpness, and tonal clarity on mini BLE thermal printers such as **`sc03h-BBFE`** (`SC03H` / `0xAE30` / `0x51 0x78` and ESC/POS BLE).

## High-Detail Photo Pipeline

- **EXIF Upright Auto-Fix & Progressive Downscaling** (`HdPhotoProcessor`): Correctly orients camera JPEGs and downscales step-by-step to preserve fine textures.
- **CLAHE Local Contrast Enhancement**: Boosts micro-detail in faces, hair, eyes, and textures without blowing out highlights.
- **Thermal Dot-Gain Compensation**: Gamma curve (`0.65–1.90`), Shadow Detail Lift, and Highlight Protection prevent muddy shadows on thermal paper.
- **Unsharp Mask Edge Sharpening**: Counteracts thermal heat spread so edges print crisply.
- **6 High-Detail Dithering Engines**:
  - **Stucki HD** (serpentine 12-neighbor error diffusion — default for Portrait HD)
  - **Jarvis HD** (serpentine Jarvis-Judice-Ninke for smooth tonal gradients)
  - **Floyd HD** (serpentine Floyd-Steinberg)
  - **Atkinson** (crisp high-contrast portraits)
  - **Halftone 8x8** (64-level ordered halftone)
  - **Sketch** (Sobel edge boost + Atkinson)
- **Printhead Speed & Cooling Control**: Slow **Ultra Clear** head speed (`0xBD = 0x0C`) + `20ms` line cooling delay + `0xAF` energy tuning + `0xAE02` XOn/XOff flow control.
- **4-Mode Comparison Strip**: Prints the center of your current photo in Stucki, Jarvis, Floyd, and Atkinson side-by-side on paper so you can compare clarity directly.
- **Framing & Polaroid Mode**: Aspect crops (`Original`, `1:1`, `3:4`, `4:3`, `16:9`), `Auto-Rotate Wide`, rotate/mirror, and Polaroid border with custom caption.

## Building the APK on GitHub

1. Create a new GitHub repository (e.g., `Thermal-Photo-Pro`).
2. Upload the contents of `C:\Users\mujju\.gemini\antigravity\scratch\ThermalPhotoPro`.
3. Ensure `.github/workflows/build-apk.yml` is present (or create it via **Actions → set up a workflow yourself** using the contents of `.github/workflows/build-apk.yml`).
4. Download **`ThermalPhotoPro-debug-apk`** (`app-debug.apk`) from the completed **Actions** run.
