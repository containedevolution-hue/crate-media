fn main() {
    println!("cargo:rerun-if-changed=artwork/crate-media.ico");
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() != Ok("windows") {
        return;
    }
    let out = std::path::PathBuf::from(std::env::var_os("OUT_DIR").unwrap());
    let icon = std::path::PathBuf::from(std::env::var_os("CARGO_MANIFEST_DIR").unwrap())
        .join("artwork/crate-media.ico");
    let resource = out.join("crate-icon.rc");
    std::fs::write(
        &resource,
        format!(
            "1 ICON \"{}\"\n",
            icon.display().to_string().replace('\\', "\\\\")
        ),
    )
    .unwrap();
    let rc = std::env::var_os("RC")
        .map(std::path::PathBuf::from)
        .or_else(|| {
            let base = std::path::Path::new("C:/Program Files (x86)/Windows Kits/10/bin");
            std::fs::read_dir(base)
                .ok()?
                .flatten()
                .map(|d| d.path().join("x64/rc.exe"))
                .filter(|p| p.is_file())
                .max()
        })
        .unwrap_or_else(|| "rc.exe".into());
    let result = out.join("crate-icon.res");
    assert!(
        std::process::Command::new(rc)
            .arg("/nologo")
            .arg("/fo")
            .arg(&result)
            .arg(resource)
            .status()
            .expect("Windows SDK resource compiler")
            .success(),
        "Could not embed the Crate media icon"
    );
    for bin in ["crate-media", "crate-media-setup"] {
        println!("cargo:rustc-link-arg-bin={bin}={}", result.display());
    }
}
