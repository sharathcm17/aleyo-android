// Looks for the messages sites show when they refuse to work with ads blocked.
// Sends nothing but the site's name and which kind of message it found.
(() => {
  const block = "ad[\\s-]?block(?:er|ers|ing)?";
  const asks = [
    new RegExp(`(?:disable|turn off|switch off|pause|deactivate|whitelist|allowlist)\\s+(?:your\\s+|the\\s+|any\\s+)?${block}`, "i"),
    new RegExp(`${block}\\s+(?:software\\s+|extension\\s+)?(?:detected|has been detected|is (?:enabled|on|active|turned on))`, "i"),
    new RegExp(`(?:you(?:'re| are)|you seem to be|looks like you(?:'re| are)) using an?\\s+${block}`, "i"),
  ];
  const denied = /^\s*(?:access denied|403\b|forbidden)/i;
  let told = false;

  function look() {
    if (told || !document.body) return;
    const text = document.body.innerText.slice(0, 20000);
    let why = asks.some((a) => a.test(text)) ? "ads" : "";
    // Only a short page whose heading says so, not an article that mentions it.
    const heading = document.querySelector("h1")?.innerText || document.title;
    if (!why && text.length < 2500 && denied.test(heading)) why = "denied";
    if (!why) return;
    told = true;
    browser.runtime.sendNativeMessage("aleyo", { host: location.host, why });
  }

  look();
  // Many sites put their message up a little after the page has loaded.
  setTimeout(look, 2500);
  setTimeout(look, 7000);
})();
