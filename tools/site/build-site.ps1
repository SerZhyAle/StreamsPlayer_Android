#requires -Version 7.0
<#
.SYNOPSIS
    S0033: renders the hosted privacy pages (site/) from the policy sources (docs/PRIVACY_POLICY*.md); S0045: and the
    product landing with the help pages.

.DESCRIPTION
    site/privacy.html, site/privacy-ru.html, site/privacy-uk.html, site/sitemap.xml and site/robots.txt are
    GENERATED. Never hand-edit them: the next run reverts the edit. Edit the markdown source (the permissions table
    inside it comes from tools/privacy/permissions.ps1) and run this script.

    (no switch)   writes the files.
    -Check        writes nothing; exits 1 and names every file that differs from what the sources render to, every
                  page that loads a script, font, image or stylesheet from another site (the policy says the pages
                  load none), and a published help page without noindex, listed in the sitemap or blocked by
                  robots.txt, and exits 0 otherwise. Run it before the privacy URL is given to the store.

    The pages follow the product-web-pages family: the byte-identical reference kit vendored at
    site/assets/sza-kit.css (PAGE-STYLE 0 and 5; its sha256 is recorded in site/assets/PROVENANCE.txt and checked
    here), a page layer linked after it, the header with the RU EN UA control and the theme button, and the footer
    with the sibling tools of SITE-FAMILY-MAP 1.17 and the one contact of its rule 3. The pages are per language
    (PAGE-STYLE 6, "Per-language secondary documentation pages") and make no request outside their own host.

    S0045 adds the product landing: index.html (English, at the site root), ru/index.html and uk/index.html (PAGE-STYLE
    amendment 3.9, per-locale pages of a product landing), rendered from the copy deck docs/site/landing-copy.json, with
    the page layer tools/site/landing.css, the application icon docs/play/icon-512.png and the Open Graph card
    docs/site/social-card-1200x630.png (both render targets of tools/store/render-store-assets.ps1) copied into assets/,
    and the bundled help pages of phone/src/main/assets/help copied to help/{en,ru,uk}/ with a noindex meta added (owner
    input D2 a). The landing set also puts the landing into the sitemap. Every page, the privacy pages included, carries
    the Open Graph card (copied into assets/ on every run) with its alt text from the copy deck (STRMOB-0170: the hosted
    pages answer the canon's SEO block, SZA-SURF02, before the landing ships).
    The landing set enters site/ only in the commit that publishes it (S0045 P9, owner input D3 a): until then
    $publishLanding below is $false and a run renders the privacy pages alone; -Landing renders the landing set anyway,
    which with -OutDir previews it outside site/. -Check also requires one h1 per page and, on a landing page, the
    canonical, the three hreflang alternates, the Open Graph image with its width, height and alt, and one
    MobileApplication JSON-LD block with no rating, review, FAQ or HowTo markup.

    STRMOB-0046 part B adds the sideload page of the APK edition (INSTALL-TRUST): install.html, install-ru.html and
    install-uk.html, rendered like the policy pages from docs/INSTALL_APK.md, docs/INSTALL_APK-ru.md and
    docs/INSTALL_APK-uk.md, listed in the sitemap and linked from the landing's download section (apkLabel).

    -Landing      includes the landing set although it is not published yet.
    -OutDir <dir> renders into <dir> instead of site/ (the vendored kit is copied along), for a preview or a scratch check.

    pwsh -NoProfile -File tools/site/build-site.ps1
    pwsh -NoProfile -File tools/site/build-site.ps1 -Check
    pwsh -NoProfile -File tools/site/build-site.ps1 -Landing -OutDir temp/S0045/site
#>
[CmdletBinding()]
param([switch]$Check, [switch]$Landing, [string]$OutDir = '')
$ErrorActionPreference = 'Stop'
$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
$utf8 = [Text.UTF8Encoding]::new($false)
$base = 'https://serzhyale.github.io/StreamsPlayer_Android'

# S0045 P9: $true in the commit that publishes the landing, after the Play listing answers 200 (owner input D3 a).
$publishLanding = $true
$withLanding = $Landing -or $publishLanding
$siteRoot = Join-Path $repoRoot 'site'
$outRoot = if ($OutDir) { [IO.Path]::GetFullPath($OutDir, $repoRoot) } else { $siteRoot }
$outLabel = if ($OutDir) { [IO.Path]::GetRelativePath($repoRoot, $outRoot).Replace('\', '/') } else { 'site' }
$copy = [IO.File]::ReadAllText((Join-Path $repoRoot 'docs/site/landing-copy.json'), $utf8) | ConvertFrom-Json -AsHashtable
$cardFile = 'assets/social-card-1200x630.png'

# One entry per hosted locale. `Key` is the PAGE-STYLE switch key (ua for Ukrainian), `Lang` the ISO code.
$pages = @(
    [pscustomobject]@{
        Key = 'en'; Lang = 'en'; Source = 'docs/PRIVACY_POLICY.md'; File = 'privacy.html'; Locale = 'en_US'
        Title = 'Privacy Policy - StreamsPlayer'
        Description = 'What StreamsPlayer for Android, Wear OS and its watch face store, send and ask permission for. The developer receives none of your data.'
        ToLight = 'Switch to light theme'; ToDark = 'Switch to dark theme'; Top = 'Back to top'; LangLabel = 'Language'
        Tools = @('Android media sorter', 'Windows media and file manager', 'Browser media sorter', 'Windows layout fixer', 'Windows ebook converter', 'Windows storage CLI', 'Windows stream player', 'Windows tray launcher', 'AI-dev methodology', 'Android and Wear OS device information', 'Android and Wear OS hiking kit', 'Android and Wear OS storage filler')
    }
    [pscustomobject]@{
        Key = 'ru'; Lang = 'ru'; Source = 'docs/PRIVACY_POLICY-ru.md'; File = 'privacy-ru.html'; Locale = 'ru_RU'
        Title = 'Политика конфиденциальности - StreamsPlayer'
        Description = 'Что приложение StreamsPlayer для Android, Wear OS и его циферблат хранят, отправляют и какие разрешения просят. Разработчик не получает никаких ваших данных.'
        ToLight = 'Переключить на светлую тему'; ToDark = 'Переключить на тёмную тему'; Top = 'Наверх'; LangLabel = 'Язык'
        Tools = @('Сортировщик медиа для Android', 'Медиа- и файловый менеджер для Windows', 'Браузерный сортировщик медиа', 'Исправление раскладки для Windows', 'Конвертер книг для Windows', 'Консоль хранилища для Windows', 'Плеер потоков для Windows', 'Трей-запускатель для Windows', 'Методология AI-разработки', 'Информация об устройстве для Android и Wear OS', 'Набор для походов для Android и Wear OS', 'Заполнитель хранилища для Android и Wear OS')
    }
    [pscustomobject]@{
        Key = 'ua'; Lang = 'uk'; Source = 'docs/PRIVACY_POLICY-uk.md'; File = 'privacy-uk.html'; Locale = 'uk_UA'
        Title = 'Політика конфіденційності - StreamsPlayer'
        Description = 'Що застосунок StreamsPlayer для Android, Wear OS і його циферблат зберігають, надсилають і які дозволи просять. Розробник не отримує жодних ваших даних.'
        ToLight = 'Перемкнути на світлу тему'; ToDark = 'Перемкнути на темну тему'; Top = 'Нагору'; LangLabel = 'Мова'
        Tools = @('Сортувальник медіа для Android', 'Медіа- та файловий менеджер для Windows', 'Браузерний сортувальник медіа', 'Виправлення розкладки для Windows', 'Конвертер книг для Windows', 'Консоль сховища для Windows', 'Програвач потоків для Windows', 'Трей-запускач для Windows', 'Методологія AI-розробки', 'Інформація про пристрій для Android і Wear OS', 'Набір для походів для Android і Wear OS', 'Заповнювач сховища для Android і Wear OS')
    }
)

# STRMOB-0046 part B (INSTALL-TRUST): the sideload page of the APK edition, one per locale, rendered like the policy
# pages from docs/INSTALL_APK*.md. Header and footer strings are the policy page's of the same language.
$installPages = @(
    [pscustomobject]@{ Lang = 'en'; Source = 'docs/INSTALL_APK.md'; File = 'install.html'
        Title = 'Install from an APK file - StreamsPlayer'
        Description = 'Install StreamsPlayer for Android, Wear OS and its watch face from GitHub Releases without Google Play: the files, what the Android warning means, what to tap and how to check the file.' }
    [pscustomobject]@{ Lang = 'ru'; Source = 'docs/INSTALL_APK-ru.md'; File = 'install-ru.html'
        Title = 'Установка из APK-файла - StreamsPlayer'
        Description = 'Установка StreamsPlayer для Android, Wear OS и его циферблата из GitHub Releases без Google Play: файлы, что значит предупреждение Android, что нажать и как проверить файл.' }
    [pscustomobject]@{ Lang = 'uk'; Source = 'docs/INSTALL_APK-uk.md'; File = 'install-uk.html'
        Title = 'Встановлення з APK-файлу - StreamsPlayer'
        Description = 'Встановлення StreamsPlayer для Android, Wear OS і його циферблата з GitHub Releases без Google Play: файли, що означає попередження Android, що натиснути і як перевірити файл.' }
) | ForEach-Object {
    $policy = $pages | Where-Object Lang -EQ $_.Lang
    [pscustomobject]@{
        Key = $policy.Key; Lang = $_.Lang; Source = $_.Source; File = $_.File; Locale = $policy.Locale
        Title = $_.Title; Description = $_.Description
        ToLight = $policy.ToLight; ToDark = $policy.ToDark; Top = $policy.Top; LangLabel = $policy.LangLabel; Tools = $policy.Tools
    }
}

# SITE-FAMILY-MAP section 2: sibling tools in map order.
# Each pair carries a leading comma: without it PowerShell flattens the outer @( .. ) into strings.
$tools = @(
    ,@('Fast Media Sorter &amp; Organizer', 'https://serzhyale.github.io/FastMediaSorter_mob_v2/')
    ,@('Fast Media Sorter &amp; Sharing for Windows', 'https://serzhyale.github.io/FastMediaSorter_Lite/')
    ,@('FastMediaSorter for Web', 'https://serzhyale.github.io/FastMediaSorter_WEB/')
    ,@('CyrFlip', 'https://serzhyale.github.io/CyrFlip/')
    ,@('doc-html-translate', 'https://serzhyale.github.io/doc-html-translate/')
    ,@('FileDO', 'https://serzhyale.github.io/FileDO/')
    ,@('STREAMS Player', 'https://serzhyale.github.io/StreamsPlayer/')
    ,@('OneClickRunner', 'https://serzhyale.github.io/OneClickRunner/')
    ,@('Universal Agent Kit', 'https://serzhyale.github.io/universal-agent-kit/')
    ,@('DeviceInfo', 'https://serzhyale.github.io/DeviceInfo_Android/')
    ,@('Tourist', 'https://serzhyale.github.io/Tourist_Android/')
    ,@('Filler', 'https://serzhyale.github.io/Filler_Android/')
)

function Read-Text([string]$path) { ([IO.File]::ReadAllText($path, $utf8)) -replace "`r`n", "`n" }
function Esc([string]$s) { [Net.WebUtility]::HtmlEncode($s) }

function ConvertTo-Body([string]$markdownPath) {
    $html = (ConvertFrom-Markdown -Path $markdownPath).Html -replace "`r`n", "`n"
    $html = [regex]::Replace($html, '(?s)<!--.*?-->\n?', '')
    $html = $html.Replace('<table>', '<div class="table-wrap"><table>').Replace('</table>', '</table></div>')
    $html = $html.Replace('<a href="http', '<a rel="noopener" href="http')
    $html.Trim()
}

# The Open Graph image lines of a page (S0045 P6, owner input D4 a); every page carries them (STRMOB-0170).
function Get-OgImage([string]$lang) {
    $alt = Esc $copy.locales[$lang].imageAlt
    "`n  <meta property=`"og:image`" content=`"$base/$cardFile`">" +
    "`n  <meta property=`"og:image:width`" content=`"1200`">" +
    "`n  <meta property=`"og:image:height`" content=`"630`">" +
    "`n  <meta property=`"og:image:alt`" content=`"$alt`">" +
    "`n  <meta name=`"twitter:image`" content=`"$base/$cardFile`">" +
    "`n  <meta name=`"twitter:image:alt`" content=`"$alt`">"
}

function Get-Grid($page) {
    (0..($tools.Count - 1) | ForEach-Object { "      <a href=`"$($tools[$_][1])`" rel=`"noopener`"><b>$($tools[$_][0])</b><span>$(Esc $page.Tools[$_])</span></a>" }) -join "`n"
}

# $set is the page's locale family (the policy pages or the install pages): alternates, the language switch and
# x-default stay inside it.
function New-Page($page, $set) {
    $url = "$base/$($page.File)"
    $body = ConvertTo-Body (Join-Path $repoRoot $page.Source)
    $alternates = ($set | ForEach-Object { "    <link rel=`"alternate`" hreflang=`"$($_.Lang)`" href=`"$base/$($_.File)`">" }) -join "`n"
    $urlOf = @{}; foreach ($o in $set) { $urlOf[$o.Key] = $o.File }
    $segButtons = ($set | Sort-Object { @('ru', 'en', 'ua').IndexOf($_.Key) } | ForEach-Object {
            $pressed = if ($_.Key -eq $page.Key) { 'true' } else { 'false' }
            "      <button type=`"button`" data-lang=`"$($_.Key)`" aria-pressed=`"$pressed`">$($_.Key.ToUpperInvariant())</button>"
        }) -join "`n"
    $noscript = ($set | ForEach-Object { "<a href=`"$($_.File)`" hreflang=`"$($_.Lang)`">$(@{ en = 'English'; ru = 'Русский'; uk = 'Українська' }[$_.Lang])</a>" }) -join ' &middot; '
    $grid = Get-Grid $page
    $ld = [ordered]@{
        '@context' = 'https://schema.org'; '@type' = 'WebPage'; name = $page.Title; description = $page.Description
        url = $url; inLanguage = $page.Lang
        publisher = [ordered]@{ '@type' = 'Person'; name = 'Serhii Zhyhunenko'; url = 'https://sza.od.ua' }
    } | ConvertTo-Json -Compress -Depth 4
    $ld = $ld.Replace('<', '<')
    $title = Esc $page.Title
    $desc = Esc $page.Description
    $og = Get-OgImage $page.Lang
    $card = if ($og) { 'summary_large_image' } else { 'summary' }

    @"
<!doctype html>
<html lang="$($page.Lang)" dir="ltr" data-theme="dark">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>$title</title>
  <meta name="description" content="$desc">
  <meta name="theme-color" content="#0a0f0a">
  <link rel="canonical" href="$url">
$alternates
  <link rel="alternate" hreflang="x-default" href="$base/$($set[0].File)">
  <meta property="og:type" content="website">
  <meta property="og:site_name" content="StreamsPlayer">
  <meta property="og:title" content="$title">
  <meta property="og:description" content="$desc">
  <meta property="og:url" content="$url">
  <meta property="og:locale" content="$($page.Locale)">$og
  <meta name="twitter:card" content="$card">
  <meta name="twitter:title" content="$title">
  <meta name="twitter:description" content="$desc">
  <!-- The product's web.favicon-ico and web.favicon-svg renditions (PRODUCT-IDENTITY rules 8 and 37), written by
       tools/identity/build-identity.ps1; the ICO names its sizes, so a browser that reads SVG takes the vector. -->
  <link rel="icon" href="assets/favicon.ico" sizes="16x16 32x32 48x48">
  <link rel="icon" href="assets/favicon.svg" type="image/svg+xml">
  <script type="application/ld+json">$ld</script>
  <!-- PAGE-STYLE section 7: theme and the touch profile are resolved before the first stylesheet, so nothing flashes.
       sza-theme holds exactly dark or light and is shared with every page of this origin. -->
  <script>
(function(){try{
  var h=document.documentElement,t=localStorage.getItem('sza-theme');
  if(t!=='dark'&&t!=='light')t=matchMedia('(prefers-color-scheme: light)').matches?'light':'dark';
  h.setAttribute('data-theme',t);
  h.setAttribute('data-ui-profile',matchMedia('(pointer: coarse)').matches?'touch':'pointer');
}catch(e){}})();
  </script>
  <link rel="stylesheet" href="assets/sza-kit.css">
  <link rel="stylesheet" href="assets/policy.css">
</head>
<body>
<div class="bg-blobs"><div class="blob blob-1"></div><div class="blob blob-2"></div><div class="blob blob-3"></div></div>
<header class="site-header">
  <span class="brand">StreamsPlayer<span class="dot">.</span></span>
  <div class="seg" role="group" aria-label="$($page.LangLabel)">
$segButtons
  </div>
  <button type="button" class="theme-btn" id="themeBtn" aria-label="$($page.ToLight)" title="$($page.ToLight)"><span class="gi gi-theme" aria-hidden="true"></span></button>
</header>
<main class="container section" id="main">
  <noscript><p class="lang-links">$noscript</p></noscript>
  <article class="policy-card">
$body
  </article>
</main>
<footer class="site-footer"><div class="container">
  <div class="tools-grid">
$grid
  </div>
  <div class="footer-bottom">
    <span>&copy; 2026 <a href="https://sza.od.ua" rel="noopener">Serhii Zhyhunenko</a></span>
    <span><a href="https://sza.od.ua" rel="noopener">sza.od.ua</a> &middot; <a href="https://github.com/SerZhyAle" rel="noopener">GitHub</a> &middot; <a href="mailto:sza@ukr.net">sza@ukr.net</a></span>
  </div>
</div></footer>
<button type="button" class="to-top" id="toTop" aria-label="$($page.Top)"><span class="gi gi-top" aria-hidden="true"></span></button>
<script>
(function(){
  var h=document.documentElement,urls={ru:'$($urlOf.ru)',en:'$($urlOf.en)',ua:'$($urlOf.ua)'};
  var tb=document.getElementById('themeBtn'),labels={light:'$($page.ToDark)',dark:'$($page.ToLight)'};
  function sync(){var l=labels[h.getAttribute('data-theme')==='light'?'light':'dark'];tb.setAttribute('aria-label',l);tb.setAttribute('title',l)}
  sync();
  tb.addEventListener('click',function(){
    var n=h.getAttribute('data-theme')==='light'?'dark':'light';
    h.setAttribute('data-theme',n);
    try{localStorage.setItem('sza-theme',n)}catch(e){}
    sync();
  });
  Array.prototype.forEach.call(document.querySelectorAll('.seg button[data-lang]'),function(b){
    b.addEventListener('click',function(){
      var k=b.getAttribute('data-lang');
      try{localStorage.setItem('sza-lang',k)}catch(e){}
      location.href=urls[k];
    });
  });
  var top=document.getElementById('toTop');
  addEventListener('scroll',function(){top.classList.toggle('show',scrollY>600)},{passive:true});
  top.addEventListener('click',function(){scrollTo({top:0})});
})();
</script>
</body>
</html>
"@ -replace "`r`n", "`n"
}

# S0045: the landing, one page per locale (PAGE-STYLE 3.9): English at the root, the others in their own directory.
$landingPages = @(
    [pscustomobject]@{ Key = 'en'; Lang = 'en'; Dir = ''; File = 'index.html'; Url = "$base/" }
    [pscustomobject]@{ Key = 'ru'; Lang = 'ru'; Dir = 'ru/'; File = 'ru/index.html'; Url = "$base/ru/" }
    [pscustomobject]@{ Key = 'ua'; Lang = 'uk'; Dir = 'uk/'; File = 'uk/index.html'; Url = "$base/uk/" }
)

function New-Landing($lp) {
    $c = $copy.locales[$lp.Lang]
    $p = $pages | Where-Object Lang -EQ $lp.Lang
    $apk = $installPages | Where-Object Lang -EQ $lp.Lang
    $pre = if ($lp.Dir) { '../' } else { '' }
    $hrefs = @{
        help = "${pre}help/$($lp.Lang)/index.html"; privacy = "$pre$($p.File)"
        portal = $copy.portalUrl; source = $copy.sourceUrl
    }
    $alternates = (($landingPages | ForEach-Object { "  <link rel=`"alternate`" hreflang=`"$($_.Lang)`" href=`"$($_.Url)`">" }) +
        "  <link rel=`"alternate`" hreflang=`"x-default`" href=`"$base/`">") -join "`n"
    $segButtons = ($landingPages | Sort-Object { @('ru', 'en', 'ua').IndexOf($_.Key) } | ForEach-Object {
            $pressed = if ($_.Key -eq $lp.Key) { 'true' } else { 'false' }
            "      <button type=`"button`" data-lang=`"$($_.Key)`" aria-pressed=`"$pressed`">$($_.Key.ToUpperInvariant())</button>"
        }) -join "`n"
    $target = @{}
    foreach ($o in $landingPages) { $t = "$pre$($o.Dir)"; $target[$o.Key] = if ($t) { $t } else { './' } }
    $noscript = ($landingPages | ForEach-Object { "<a href=`"$($target[$_.Key])`" hreflang=`"$($_.Lang)`">$(@{ en = 'English'; ru = 'Русский'; uk = 'Українська' }[$_.Lang])</a>" }) -join ' &middot; '
    $cards = { param($items) ($items | ForEach-Object { "      <div class=`"card`"><h3>$(Esc $_.title)</h3><p>$(Esc $_.text)</p></div>" }) -join "`n" }
    $guides = ($c.guides | ForEach-Object { "      <div class=`"card`"><h3><a href=`"$($hrefs[$_.key])`"$(if ($hrefs[$_.key] -like 'http*') { ' rel="noopener"' })>$(Esc $_.label)</a></h3><p>$(Esc $_.text)</p></div>" }) -join "`n"
    $n = 0
    $details = ($c.details | ForEach-Object { $n++; "    <details class=`"sec`"><summary><span class=`"secnum`">$('{0:d2}' -f $n)</span> $(Esc $_.title)</summary><p>$(Esc $_.text)</p></details>" }) -join "`n"
    $steps = ($c.steps | ForEach-Object { "      <li>$(Esc $_)</li>" }) -join "`n"
    $ld = [ordered]@{
        '@context' = 'https://schema.org'; '@type' = 'MobileApplication'; name = $copy.name; description = $c.sentence
        url = $lp.Url; inLanguage = $lp.Lang; operatingSystem = 'Android, Wear OS'; applicationCategory = 'MultimediaApplication'
        image = "$base/$cardFile"; installUrl = $copy.playUrl
        offers = [ordered]@{ '@type' = 'Offer'; price = '0'; priceCurrency = 'USD' }
        license = 'https://opensource.org/licenses/MIT'
        author = [ordered]@{ '@type' = 'Person'; name = 'Serhii Zhyhunenko'; url = 'https://sza.od.ua' }
    } | ConvertTo-Json -Compress -Depth 4
    $ld = $ld.Replace('<', '<')
    $title = Esc $c.title
    $desc = Esc $c.description
    $og = Get-OgImage $lp.Lang
    # PAGE-STYLE 3.9 item 3: only the root forwards, and only on an explicit choice (a locale query or a stored sza-lang).
    $forward = if ($lp.Dir) { '' } else {
        "`n  var q=new URLSearchParams(location.search).get('lang'),k=/^(en|ru|ua|uk)$/.test(q||'')?q:localStorage.getItem('sza-lang');" +
        "`n  if(k==='uk')k='ua';var f={ru:'ru/',ua:'uk/'}[k];" +
        "`n  if(f){if(q)localStorage.setItem('sza-lang',k);location.replace(f);return}"
    }

    @"
<!doctype html>
<html lang="$($lp.Lang)" dir="ltr" data-theme="dark">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>$title</title>
  <meta name="description" content="$desc">
  <meta name="theme-color" content="#0a0f0a">
  <link rel="canonical" href="$($lp.Url)">
$alternates
  <meta property="og:type" content="website">
  <meta property="og:site_name" content="StreamsPlayer">
  <meta property="og:title" content="$title">
  <meta property="og:description" content="$desc">
  <meta property="og:url" content="$($lp.Url)">
  <meta property="og:locale" content="$($p.Locale)">$og
  <meta name="twitter:card" content="summary_large_image">
  <meta name="twitter:title" content="$title">
  <meta name="twitter:description" content="$desc">
  <script type="application/ld+json">$ld</script>
  <!-- PAGE-STYLE section 7: theme and the touch profile are resolved before the first stylesheet, so nothing flashes.
       sza-theme holds exactly dark or light and is shared with every page of this origin. -->
  <script>
(function(){try{$forward
  var h=document.documentElement,t=localStorage.getItem('sza-theme');
  if(t!=='dark'&&t!=='light')t=matchMedia('(prefers-color-scheme: light)').matches?'light':'dark';
  h.setAttribute('data-theme',t);
  h.setAttribute('data-ui-profile',matchMedia('(pointer: coarse)').matches?'touch':'pointer');
}catch(e){}})();
  </script>
  <link rel="stylesheet" href="${pre}assets/sza-kit.css">
  <link rel="stylesheet" href="${pre}assets/landing.css">
  <!-- The product's web.favicon-ico and web.favicon-svg renditions (PRODUCT-IDENTITY rules 8 and 37), written by
       tools/identity/build-identity.ps1; the ICO names its sizes, so a browser that reads SVG takes the vector. -->
  <link rel="icon" href="${pre}assets/favicon.ico" sizes="16x16 32x32 48x48">
  <link rel="icon" href="${pre}assets/favicon.svg" type="image/svg+xml">
</head>
<body>
<div class="bg-blobs"><div class="blob blob-1"></div><div class="blob blob-2"></div><div class="blob blob-3"></div></div>
<header class="site-header">
  <span class="brand">StreamsPlayer<span class="dot">.</span></span>
  <a class="nav-link" href="$($hrefs.help)">$(Esc $c.nav.help)</a>
  <div class="seg" role="group" aria-label="$($p.LangLabel)">
$segButtons
  </div>
  <button type="button" class="theme-btn" id="themeBtn" aria-label="$($p.ToLight)" title="$($p.ToLight)"><span class="gi gi-theme" aria-hidden="true"></span></button>
  <a class="btn btn-ghost" href="#get">$(Esc $c.nav.get)</a>
</header>
<main class="container" id="main">
  <noscript><p class="lang-links">$noscript</p></noscript>
  <section class="hero">
    <div class="identity">
      <img class="product-icon" src="${pre}assets/icon-512.png" width="104" height="104" alt="">
      <div>
        <p class="product-name">$(Esc $copy.name)</p>
        <p class="kicker">$(Esc $c.type)</p>
      </div>
    </div>
    <h1>$(Esc $c.h1)</h1>
    <p class="tagline">$(Esc $c.sentence)</p>
    <p class="lead">$(Esc $c.whatfor)</p>
  </section>
  <section class="section" aria-labelledby="what">
    <h2 id="what">$(Esc $c.scenariosTitle)</h2>
    <div class="grid">
$(& $cards $c.scenarios)
    </div>
  </section>
  <section class="get" id="get" aria-labelledby="get-title">
    <h2 id="get-title">$(Esc $c.getTitle)</h2>
    <p class="whatfor">$(Esc $c.getWhat)</p>
    <div class="channels">
      <a class="btn btn-primary" href="$($copy.playUrl)" rel="noopener">$(Esc $c.playLabel)</a>
      <a class="btn" href="$($copy.watchfacePlayUrl)" rel="noopener">$(Esc $c.watchfacePlayLabel)</a>
      <a class="btn" href="$pre$($apk.File)">$(Esc $c.apkLabel)</a>
      <a class="btn" href="$($copy.sourceUrl)" rel="noopener">$(Esc $c.sourceLabel)</a>
    </div>
    <ol class="quickstart">
$steps
    </ol>
  </section>
  <section class="section" aria-labelledby="features">
    <h2 id="features">$(Esc $c.featuresTitle)</h2>
    <div class="grid">
$(& $cards $c.features)
    </div>
  </section>
  <section class="section" aria-labelledby="guides">
    <h2 id="guides">$(Esc $c.guidesTitle)</h2>
    <div class="grid">
$guides
    </div>
  </section>
  <section class="section" aria-labelledby="details">
    <h2 id="details">$(Esc $c.detailsTitle)</h2>
$details
  </section>
</main>
<footer class="site-footer"><div class="container">
  <div class="tools-grid">
$(Get-Grid $p)
  </div>
  <div class="footer-bottom">
    <span>&copy; 2026 <a href="https://sza.od.ua" rel="noopener">Serhii Zhyhunenko</a></span>
    <span><a href="https://sza.od.ua" rel="noopener">sza.od.ua</a> &middot; <a href="https://github.com/SerZhyAle" rel="noopener">GitHub</a> &middot; <a href="mailto:sza@ukr.net">sza@ukr.net</a></span>
  </div>
</div></footer>
<button type="button" class="to-top" id="toTop" aria-label="$($p.Top)"><span class="gi gi-top" aria-hidden="true"></span></button>
<script>
(function(){
  var h=document.documentElement,urls={ru:'$($target.ru)',en:'$($target.en)',ua:'$($target.ua)'};
  var tb=document.getElementById('themeBtn'),labels={light:'$($p.ToDark)',dark:'$($p.ToLight)'};
  function sync(){var l=labels[h.getAttribute('data-theme')==='light'?'light':'dark'];tb.setAttribute('aria-label',l);tb.setAttribute('title',l)}
  sync();
  tb.addEventListener('click',function(){
    var n=h.getAttribute('data-theme')==='light'?'dark':'light';
    h.setAttribute('data-theme',n);
    try{localStorage.setItem('sza-theme',n)}catch(e){}
    sync();
  });
  Array.prototype.forEach.call(document.querySelectorAll('.seg button[data-lang]'),function(b){
    b.addEventListener('click',function(){
      var k=b.getAttribute('data-lang');
      try{localStorage.setItem('sza-lang',k)}catch(e){}
      location.href=urls[k];
    });
  });
  var top=document.getElementById('toTop');
  addEventListener('scroll',function(){top.classList.toggle('show',scrollY>600)},{passive:true});
  top.addEventListener('click',function(){scrollTo({top:0})});
})();
</script>
</body>
</html>
"@ -replace "`r`n", "`n"
}

# The leading comma keeps the byte[] whole: without it the pipeline unrolls it into object[].
function Read-Bytes([string]$rel) { , [IO.File]::ReadAllBytes((Join-Path $repoRoot $rel)) }

# Keys are paths under the output root; a value is page text or, for a copied binary or asset, its bytes.
$expected = [ordered]@{}
if ($withLanding) { foreach ($lp in $landingPages) { $expected[$lp.File] = New-Landing $lp } }
foreach ($page in $pages) { $expected[$page.File] = New-Page $page $pages }
foreach ($page in $installPages) { $expected[$page.File] = New-Page $page $installPages }
$siteUrls = @()
if ($withLanding) {
    $siteUrls += , @($landingPages | ForEach-Object { [pscustomobject]@{ Loc = $_.Url; Alt = @($landingPages | ForEach-Object { , @($_.Lang, $_.Url) }) } })
}
$siteUrls += , @($pages | ForEach-Object { [pscustomobject]@{ Loc = "$base/$($_.File)"; Alt = @($pages | ForEach-Object { , @($_.Lang, "$base/$($_.File)") }) } })
$siteUrls += , @($installPages | ForEach-Object { [pscustomobject]@{ Loc = "$base/$($_.File)"; Alt = @($installPages | ForEach-Object { , @($_.Lang, "$base/$($_.File)") }) } })
$expected['sitemap.xml'] = (@('<?xml version="1.0" encoding="UTF-8"?>', '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9" xmlns:xhtml="http://www.w3.org/1999/xhtml">') +
    @($siteUrls | ForEach-Object { $_ } | ForEach-Object {
            @('  <url>', "    <loc>$($_.Loc)</loc>") +
            @($_.Alt | ForEach-Object { "    <xhtml:link rel=`"alternate`" hreflang=`"$($_[0])`" href=`"$($_[1])`"/>" }) +
            @('  </url>')
        }) + @('</urlset>', '')) -join "`n"
$expected['robots.txt'] = "User-agent: *`nAllow: /`n`nSitemap: $base/sitemap.xml`n"
$expected['.nojekyll'] = ''
$expected[$cardFile] = Read-Bytes 'docs/site/social-card-1200x630.png'
# The product's favicon (PRODUCT-IDENTITY rule 8, STRMOB-0167): every page links it, so the build serves the
# web.favicon-ico rendition the identity generator wrote beside the help pages.
$expected['assets/favicon.ico'] = Read-Bytes 'phone/src/main/assets/help/favicon.ico'
# The web.favicon-svg rendition (rule 37, STRMOB-0193): the identity generator writes it into site/assets/ itself; a
# build into another -OutDir takes the same bytes.
$expected['assets/favicon.svg'] = Read-Bytes 'site/assets/favicon.svg'
if ($withLanding) {
    $expected['assets/landing.css'] = Read-Text (Join-Path $repoRoot 'tools/site/landing.css')
    $expected['assets/icon-512.png'] = Read-Bytes 'docs/play/icon-512.png'
    # Owner input D2 a: the bundled help pages, published with noindex (DOC-EXTERNAL-QUALITY section 8 item O).
    $helpSource = 'phone/src/main/assets/help'
    foreach ($lang in 'en', 'ru', 'uk') {
        foreach ($file in Get-ChildItem -LiteralPath (Join-Path $repoRoot "$helpSource/$lang") -File -Filter '*.html' | Sort-Object Name) {
            $text = Read-Text $file.FullName
            $marked = ([regex]'<meta charset="utf-8">\n').Replace($text, "<meta charset=`"utf-8`">`n<meta name=`"robots`" content=`"noindex`">`n", 1)
            $expected["help/$lang/$($file.Name)"] = $marked
        }
    }
    $expected['help/help.css'] = Read-Bytes "$helpSource/help.css"
    $expected['help/favicon.ico'] = Read-Bytes "$helpSource/favicon.ico"
    # The .png entries are the help.head rendition the generated pages embed beside their titles.
    foreach ($file in Get-ChildItem -LiteralPath (Join-Path $repoRoot "$helpSource/img") -File | Where-Object Extension -In '.jpg', '.svg', '.png' | Sort-Object Name) {
        $expected["help/img/$($file.Name)"] = [IO.File]::ReadAllBytes($file.FullName)
    }
}
if ($outRoot -ne $siteRoot) {
    foreach ($name in 'sza-kit.css', 'policy.css', 'PROVENANCE.txt') { $expected["assets/$name"] = Read-Bytes "site/assets/$name" }
}

$problems = [Collections.Generic.List[string]]::new()
foreach ($rel in $expected.Keys) {
    $path = Join-Path $outRoot $rel
    $value = $expected[$rel]
    if ($Check) {
        if (-not (Test-Path -LiteralPath $path)) { $problems.Add("$outLabel/$rel is missing - run tools/site/build-site.ps1"); continue }
        $same = if ($value -is [byte[]]) { [Linq.Enumerable]::SequenceEqual([byte[]][IO.File]::ReadAllBytes($path), $value) } else { (Read-Text $path) -ceq $value }
        if (-not $same) { $problems.Add("$outLabel/$rel differs from what its sources render to - run tools/site/build-site.ps1 (never hand-edit it)") }
    }
    else {
        New-Item -ItemType Directory -Force -Path (Split-Path $path) | Out-Null
        if ($value -is [byte[]]) { [IO.File]::WriteAllBytes($path, $value) } else { [IO.File]::WriteAllText($path, $value, $utf8) }
        Write-Host "site: wrote $outLabel/$rel"
    }
}

# The vendored kit is read-only: it must still be the bytes recorded when it was copied.
$provenance = Join-Path $outRoot 'assets/PROVENANCE.txt'
$kit = Join-Path $outRoot 'assets/sza-kit.css'
if (-not (Test-Path -LiteralPath $kit) -or -not (Test-Path -LiteralPath $provenance)) {
    $problems.Add("$outLabel/assets/sza-kit.css or $outLabel/assets/PROVENANCE.txt is missing")
}
else {
    $recorded = [regex]::Match((Read-Text $provenance), '(?m)^sza-kit\.css sha256 ([0-9a-f]{64})$')
    $actual = (Get-FileHash -LiteralPath $kit -Algorithm SHA256).Hash.ToLowerInvariant()
    if (-not $recorded.Success) { $problems.Add("$outLabel/assets/PROVENANCE.txt has no `"sza-kit.css sha256 <hash>`" line") }
    elseif ($recorded.Groups[1].Value -ne $actual) { $problems.Add("$outLabel/assets/sza-kit.css (sha256 $actual) is not the vendored kit recorded in PROVENANCE.txt - the kit is never edited here") }
}

# "The pages load no script, font, image or tracker from any other site" - proved, not asserted.
foreach ($rel in ($expected.Keys | Where-Object { $_ -like '*.html' })) {
    $html = $expected[$rel]
    $loads = [regex]::Matches($html, '(?i)<(script|img|iframe|source|video|audio|embed|object)\b[^>]*\b(src|data)\s*=\s*["'']?(https?:)?//') +
        [regex]::Matches($html, '(?i)<link\b[^>]*\brel\s*=\s*["''](stylesheet|preload|preconnect|prefetch|icon)["''][^>]*\bhref\s*=\s*["'']?(https?:)?//')
    foreach ($m in $loads) { $problems.Add("$outLabel/$rel loads a resource from another site: $($m.Value)") }
    if (([regex]::Matches($html, '<h1[\s>]')).Count -ne 1) { $problems.Add("$outLabel/$rel must have exactly one h1") }
}

# S0045 P6 and acceptance 3: the head of every landing page.
if ($withLanding) {
    foreach ($lp in $landingPages) {
        $html = $expected[$lp.File]
        $need = @(
            @('one canonical', '<link rel="canonical" '),
            @('the en alternate', '<link rel="alternate" hreflang="en" '),
            @('the ru alternate', '<link rel="alternate" hreflang="ru" '),
            @('the uk alternate', '<link rel="alternate" hreflang="uk" '),
            @('og:image', '<meta property="og:image" '),
            @('og:image:width', '<meta property="og:image:width" '),
            @('og:image:height', '<meta property="og:image:height" '),
            @('og:image:alt', '<meta property="og:image:alt" '),
            @('one MobileApplication block', '"@type":"MobileApplication"'))
        foreach ($n in $need) {
            $count = ([regex]::Matches($html, [regex]::Escape($n[1]))).Count
            if ($count -ne 1) { $problems.Add("$outLabel/$($lp.File) must carry $($n[0]) exactly once (found $count)") }
        }
        if ($html -match '(?i)"(aggregateRating|review|FAQPage|HowTo|softwareVersion)"') { $problems.Add("$outLabel/$($lp.File) carries $($Matches[1]) markup; the JSON-LD block states only true facts") }
        if ($html -match '(?i)utm_') { $problems.Add("$outLabel/$($lp.File) carries a utm_ parameter") }
    }
}

# DOC-EXTERNAL-QUALITY section 8 item O and CONTEXT-HELP section 7 item G: a help page published on the site carries
# noindex, is out of the sitemap, and robots.txt does not block it (S0051).
$helpRoot = Join-Path $outRoot 'help'
if (Test-Path -LiteralPath $helpRoot -PathType Container) {
    foreach ($file in Get-ChildItem -LiteralPath $helpRoot -Recurse -File -Filter '*.html') {
        if ((Read-Text $file.FullName) -notmatch '<meta name="robots" content="noindex">') {
            $problems.Add("$outLabel/help/$([IO.Path]::GetRelativePath($helpRoot, $file.FullName).Replace('\', '/')) carries no noindex meta")
        }
    }
}
if ($Check) {
    foreach ($rel in 'sitemap.xml', 'robots.txt') {
        $path = Join-Path $outRoot $rel
        if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { continue }
        $text = Read-Text $path
        if ($rel -like '*sitemap*' -and $text -match '<loc>[^<]*/help/') { $problems.Add("$outLabel/$rel lists a help page; a published help page is not in the sitemap") }
        if ($rel -like '*robots*' -and $text -match '(?im)^\s*Disallow:\s*/?help\b') { $problems.Add("$outLabel/$rel blocks the help pages; they stay crawlable") }
    }
}

if ($problems.Count) {
    $problems | ForEach-Object { Write-Host "FAIL site: $_" }
    exit 1
}
$landingNote = if ($withLanding) { " and $($landingPages.Count) landing pages with the help" } else { '' }
if ($Check) { Write-Host "OK site: $($pages.Count + $installPages.Count) pages$landingNote in $outLabel, sitemap and robots equal their sources; the kit is the vendored one; no outside loads." }
exit 0
