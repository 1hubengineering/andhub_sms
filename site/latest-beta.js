(() => {
  const repository = "1hubengineering/andhub_sms";
  const releasesUrl = `https://github.com/${repository}/releases`;
  const version = document.querySelector("#download-version");
  const apk = document.querySelector("#download-apk");
  const details = document.querySelector("#download-details");
  const checksums = document.querySelector("#download-checksums");
  const notices = document.querySelector("#download-notices");
  const releaseLink = document.querySelector("#download-release");

  function downloadLinks(release) {
    const tag = /^andhub-sms-beta-([1-9]\d{0,8})$/.exec(release?.tag_name);
    if (!tag || release.draft || !release.published_at || !Array.isArray(release.assets)) {
      return null;
    }
    const build = Number(tag[1]);
    const base = `${releasesUrl}/download/${tag[0]}`;
    const assets = {
      apk: `${base}/AndHub-SMS-Beta-${build}-arm64-signed.apk`,
      checksums: `${base}/SHA256SUMS.txt`,
      notices: `${base}/andhub-${build}-notices.zip`,
    };
    const uploaded = new Set(release.assets.filter(asset => asset?.state === "uploaded")
      .map(asset => asset.browser_download_url));
    if (!Object.values(assets).every(url => uploaded.has(url))) {
      return null;
    }
    return { build, assets, release: `${releasesUrl}/tag/${tag[0]}` };
  }

  async function refreshDownload() {
    try {
      const response = await fetch(`https://api.github.com/repos/${repository}/releases?per_page=30`, {
        credentials: "omit",
        signal: AbortSignal.timeout(5000),
      });
      if (!response.ok) return;
      const releases = await response.json();
      if (!Array.isArray(releases)) return;
      const current = releases.map(downloadLinks).filter(Boolean)
        .sort((left, right) => right.build - left.build)[0];
      if (!current) {
        version.textContent = "See GitHub Releases for available Android builds.";
        apk.href = releasesUrl;
        apk.textContent = "Browse GitHub Releases";
        details.hidden = true;
        return;
      }
      version.textContent = `Beta ${current.build} · Android ARM64`;
      apk.href = current.assets.apk;
      checksums.href = current.assets.checksums;
      notices.href = current.assets.notices;
      releaseLink.href = current.release;
    } catch {
      // Keep the verified download that is already in the page.
    }
  }

  refreshDownload();
})();
