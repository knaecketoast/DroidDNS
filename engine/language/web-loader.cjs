// Android only. Keep upstream's translation files, lazy loading, login and
// dashboard intact. The persistent language is chosen on the phone.
module.exports = function (source) {
    const file = this.resourcePath.replaceAll('\\', '/');
    // Keep the upstream copyright in the footer. The header only identifies
    // the independent app, without importing an upstream wordmark or shield.
    if (file.endsWith('/common/ui/Sidebar/Logo.tsx')) {
        if (!source.includes('export const Logo = ') || !source.includes('<svg')) throw Error('Review header');
        return `export const Logo = () => (
            <span data-droiddns-name="" style={{color:'var(--default-main-text)', 'font-weight':600,
                'font-size':'1.2rem', 'line-height':'24px'}}>DroidDNS</span>
        );`;
    }
    if (file.endsWith('/common/ui/Icons/Icons.tsx')) {
        // The setup guide labels each operating system in text. Keep its icon
        // references and use simple independent monitor and phone outlines.
        const monitor = '<rect x="2" y="4" width="20" height="13" rx="2"/><path d="M12 17v4M7 21h10"/>';
        const phone = '<rect x="6" y="2" width="12" height="20" rx="2"/><path d="M10 19h4"/>';
        for (const [id, shape] of Object.entries({ windows: monitor, mac: monitor, android: phone, ios: phone })) {
            const start = '<symbol id="' + id + '"';
            const end = source.indexOf('</symbol>', source.indexOf(start));
            if (source.split(start).length !== 2 || end < 0) throw Error('Review setup icons');
            source = source.slice(0, source.indexOf(start)) + start +
                ' viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round">' +
                shape + source.slice(end);
        }
        return source;
    }
    if (file.endsWith('/img/router.svg')) {
        return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 544 408">
            <g stroke="#476578" stroke-width="12" stroke-linecap="round" fill="none">
                <path d="M136 232V92 M408 232V92"/>
                <rect x="88" y="232" width="368" height="82" rx="24"/>
                <path d="M145 273h1 M181 273h1 M217 273h1 M332 273h68"/>
            </g>
        </svg>`;
    }
    // Keep links on this origin. An explicit target lets the browser and the
    // Android WebView open the static document outside Solid's SPA router.
    const licenses = `<a data-droiddns-licenses="" target="_self"
        class={cn(theme.link.link, theme.link.hoverDecoration)}
        href={intl.getUILanguage() === 'de' ? '/assets/licenses-de.html' : '/assets/licenses-en.html'}>
        {intl.getUILanguage() === 'de' ? 'Lizenzen' : 'Licenses'}
    </a>`;
    if (file.endsWith('/common/ui/Footer/Footer.tsx')) {
        const copyright = '<div class={s.copyright}>&copy; 2018–{getYear()} AdGuard Home</div>';
        if (source.split(copyright).length !== 2) throw Error('Review AdGuard Home footer');
        return source.replace(copyright, copyright + '\n' + licenses);
    }
    if (file.endsWith('/common/ui/AuthLayout/AuthLayout.tsx')) {
        const end = '</main>';
        if (source.split(end).length !== 2) throw Error('Review login and password recovery layout');
        return "import intl from 'panel/common/intl';\n" + source.replace(end, end + `
            <footer style={{ padding: '20px 12px', 'text-align': 'center', color: 'var(--default-main-text)' }}>
                © 2018–{new Date().getFullYear()} AdGuard Home · {' '}${licenses}
            </footer>`);
    }
    if (file.endsWith('/common/intl/locales.generated.ts')) {
        const filtered = source
            .split('\n')
            .filter(line => !line.includes('webpackChunkName:') || line.trimStart().startsWith('de:'))
            .join('\n')
            .replace(/export const LOCALE_CODES = new Set\(\[.*?\]\);/s,
                "export const LOCALE_CODES = new Set(['de', 'en']);");
        if ((filtered.match(/webpackChunkName:/g) || []).length !== 2 ||
            !filtered.includes("new Set(['de', 'en'])")) throw Error('Review locale registration');
        return filtered;
    }
    if (file.endsWith('/common/intl/index.ts')) {
        // Older installations can have a third language in browser storage.
        const begin = source.indexOf('const resolveLanguage = ');
        const end = source.indexOf('export const i18n = ', begin);
        if (begin < 0 || end < 0) throw Error('Review language resolver');
        const localized = source.slice(0, begin) +
            "const resolveLanguage = (lng: string): LocalesType => " +
            "(/^de(?:-|$)/i.test(lng) ? 'de' : 'en') as LocalesType;\n\n" + source.slice(end);
        // A stored German locale may still be loading when the signed-in
        // dashboard receives English from the server. Last request wins.
        const preload = 'await preloadLocale(resolved);';
        const start = 'changeLanguage: async (newLang: LocalesType) => {';
        const declaration = 'const intl = {';
        for (const token of [start, declaration, preload]) {
            if (localized.split(token).length !== 2) throw Error('Review locale preload');
        }
        return localized
            .replace(declaration, 'let languageRequest = 0;\n' + declaration)
            .replace(start, start + '\nconst request = ++languageRequest;')
            .replace(preload, preload + '\nif (request !== languageRequest) return;');
    }
    if (!file.endsWith('/common/ui/LanguageDropdown/LanguageDropdown.tsx') ||
        !source.includes('export const LanguageDropdown = ')) throw Error('Review language component');
    // No second switch that appears to persist, but resets on the next visit.
    return `
        export const LanguageDropdown = (props: {value: string}) => (
            <span data-droiddns-language={props.value}
                  title={props.value === 'de' ? 'Sprache in DroidDNS ändern' : 'Change language in DroidDNS'}>
                {props.value === 'de' ? 'Deutsch' : 'English'}
            </span>
        );
    `;
};
