use std::path::Path;

// Match the original cartridge import bounds. A cartridge is data interpreted by
// the sandboxed Game Boy core; it is never executed as a host program.
pub fn validate(path: &Path) -> anyhow::Result<()> {
    anyhow::ensure!(
        (0x150..=16_000_000).contains(&path.metadata()?.len()),
        "Choose a Game Boy or Game Boy Color cartridge under 16 MB."
    );
    Ok(())
}
