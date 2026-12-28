"""Everblock's changes to Horizon (LGPL-3.0-or-later), applied to a checkout before building: android.py CHECKOUT

1. Hard links: Android refuses them inside apps. server.toml is published with one, falling back to an atomic rename
   that is only built for Linux, macOS and Windows. Rewritten region files (old worlds being upgraded) use one too.
2. Main thread stack: the game stops at launch on systems it can't measure the stack on. Android has Linux's kernel
   interfaces for it (getrlimit, /proc/self/maps, pthread_getattr_np), so it takes the Linux code.
"""
import pathlib
import sys

LINUX = 'target_os = "linux"'
BOTH = 'any(target_os = "linux", target_os = "android")'
LAUNCH = "crates/horizon-server-launch/"
CONFIG = LAUNCH + "src/config.rs"

# (file, old, new, how many times old must be there)
EDITS = [
    (LAUNCH + "Cargo.toml", f"cfg(any({LINUX}, ", f"cfg(any({BOTH}, ", 1),
    (CONFIG, f"#[cfg(any({LINUX}, target_os = \"macos\", windows))]\n    let published",
     f"#[cfg(any({BOTH}, target_os = \"macos\", windows))]\n    let published", 1),
    (CONFIG, f"#[cfg(not(any({LINUX}, target_os = \"macos\", windows)))]\n    let published",
     f"#[cfg(not(any({BOTH}, target_os = \"macos\", windows)))]\n    let published", 1),
    (CONFIG, f"#[cfg(any({LINUX}, target_os = \"macos\"))]\nfn rename_new",
     f"#[cfg(any({BOTH}, target_os = \"macos\"))]\nfn rename_new", 1),
    ("crates/horizon-world/src/region.rs",
     "        fs::hard_link(&self.temporary, &self.destination)?;\n",
     """        #[cfg(not(target_os = "android"))]
        fs::hard_link(&self.temporary, &self.destination)?;
        // Android refuses hard links inside apps.
        #[cfg(target_os = "android")]
        {
            if self.destination.try_exists()? {
                return Err(io::ErrorKind::AlreadyExists.into());
            }
            fs::rename(&self.temporary, &self.destination)?;
        }
""", 1),
    ("crates/horizon-guest-stack/src/lib.rs", LINUX, BOTH, None),
]

root = pathlib.Path(sys.argv[1])
texts = {}
for name, old, new, count in EDITS:
    text = texts.get(name) or (root / name).read_bytes().decode("utf-8")
    found = text.count(old)
    if BOTH in text and count is None or found == 0 or (count is not None and found != count):
        sys.exit(f"{name}: expected {count or 'some'} matches, found {found}, or already patched. "
                 f"Nothing was changed. If Horizon changed, update this patch:\n{old}")
    texts[name] = text.replace(old, new)
# Written only once every edit has matched, so a checkout is never left half patched.
for name, text in texts.items():
    (root / name).write_bytes(text.encode("utf-8"))
print(f"patched {len(texts)} files")
