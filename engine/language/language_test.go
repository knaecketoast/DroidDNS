// SPDX-License-Identifier: GPL-3.0-only
package home

import (
	"context"
	"crypto/tls"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/netip"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/AdguardTeam/AdGuardHome/internal/aghhttp"
	"github.com/AdguardTeam/AdGuardHome/internal/aghtls"
	"github.com/stretchr/testify/require"
	"golang.org/x/crypto/bcrypt"
)

func TestDroidDNSLanguageFile(t *testing.T) {
	t.Chdir(t.TempDir())
	t.Setenv("DROIDDNS_LANGUAGE", "en")
	require.Equal(t, "en", dgLanguage("fr"))
	for _, invalid := range []string{"", "d", "de\n", "en\x00", "fr", "DE", "\xff\xfe", strings.Repeat("de", 4096)} {
		require.NoError(t, os.WriteFile(dgLanguageFile, []byte(invalid), 0600))
		require.Equal(t, "en", dgLanguage("fr"))
	}
	require.NoError(t, os.WriteFile(dgLanguageFile, []byte("de"), 0600))
	require.Equal(t, "de", dgLanguage("fr"))
	for _, off := range []string{"", "fr", "de\n", "EN"} {
		t.Setenv("DROIDDNS_LANGUAGE", off)
		require.Equal(t, "fr", dgLanguage("fr"))
	}
	t.Setenv("DROIDDNS_LANGUAGE", "en")
	require.NoError(t, os.Rename(dgLanguageFile, "other"))
	if os.Symlink("other", dgLanguageFile) == nil {
		require.Equal(t, "en", dgLanguage("fr"))
		require.NoError(t, os.Remove(dgLanguageFile))
	}
	require.NoError(t, os.Mkdir(dgLanguageFile, 0700))
	require.Equal(t, "en", dgLanguage("fr"))
}

func TestDroidDNSLanguageWeb(t *testing.T) {
	assets, err := filepath.Abs("../..")
	require.NoError(t, err)
	work := t.TempDir()
	t.Chdir(work)
	oldLanguage, oldTheme, oldHosts := config.Language, config.Theme, config.DNS.BindHosts
	defer func() { config.Language, config.Theme, config.DNS.BindHosts = oldLanguage, oldTheme, oldHosts }()
	config.Language, config.Theme = "fr", ThemeLight
	config.DNS.BindHosts = []netip.Addr{netip.MustParseAddr("127.0.0.1")}
	hash, err := bcrypt.GenerateFromPassword([]byte(testPassword), bcrypt.MinCost)
	require.NoError(t, err)
	auth, err := newAuth(t.Context(), &authConfig{
		baseLogger: testLogger, rateLimiter: emptyRateLimiter{}, trustedProxies: testTrustedProxies,
		dbFilename: filepath.Join(work, "sessions.db"), sessionTTL: time.Hour,
		users: []webUser{{Name: testUsername, PasswordHash: string(hash)}},
	})
	require.NoError(t, err)
	defer auth.close(context.Background())
	manager, err := aghtls.NewDefaultManager(t.Context(), &aghtls.DefaultManagerConfig{Logger: testLogger})
	require.NoError(t, err)
	mw, mux := &webMw{}, http.NewServeMux()
	web := newTestWeb(t, &webConfig{
		clientBuildFS: os.DirFS(assets), workDir: work, auth: auth, tlsManager: manager, mux: mux,
		httpReg: aghhttp.NewDefaultRegistrar(mux, mw.wrap),
	})
	mw.set(web)
	lan := droidDNSLAN{bind: netip.MustParseAddrPort("192.168.10.2:8443"), clients: netip.MustParsePrefix("192.168.10.0/24")}
	local := web.wrapMux(testLogger)
	remote := lan.protect(web.authenticatedMux(testLogger))
	for _, fromLAN := range []bool{false, true} {
		request := func(method, path, body string, signed bool, code int) *httptest.ResponseRecorder {
			t.Helper()
			r := httptest.NewRequest(method, path, strings.NewReader(body))
			r.Host, r.RemoteAddr = "127.0.0.1:8080", "127.0.0.1:1234"
			h := local
			if fromLAN {
				r.TLS, r.Host, r.RemoteAddr = &tls.ConnectionState{}, lan.bind.String(), "192.168.10.10:1234"
				h = remote
			}
			if signed {
				r.SetBasicAuth(testUsername, testPassword)
			}
			if body != "" {
				r.Header.Set("Content-Type", "application/json")
				if fromLAN {
					r.Header.Set("Origin", "https://"+r.Host)
				}
			}
			w := httptest.NewRecorder()
			h.ServeHTTP(w, r)
			require.Equal(t, code, w.Code, "LAN=%t %s %s", fromLAN, method, path)
			return w
		}
		get := func(path string, signed bool, code int) *httptest.ResponseRecorder {
			t.Helper()
			return request("GET", path, "", signed, code)
		}
		t.Setenv("DROIDDNS_LANGUAGE", "")
		require.Equal(t, "/login.html", get("/", false, 302).Header().Get("Location"))
		get("/login.html", false, 200)
		var profile profileJSON
		require.NoError(t, json.Unmarshal(get("/control/profile", true, 200).Body.Bytes(), &profile))
		require.Equal(t, "fr", profile.Language)
		t.Setenv("DROIDDNS_LANGUAGE", "en")
		for _, path := range []string{"/control/status", "/control/profile"} {
			get(path, false, 401)
		}
		require.Equal(t, "/", get("/login.html", true, 302).Header().Get("Location"))
		for _, lang := range []string{"de", "en"} {
			require.NoError(t, os.WriteFile("next", []byte(lang), 0600))
			require.NoError(t, os.Rename("next", dgLanguageFile))
			// The static documents use AGH's existing public assets path.
			// Check both sides of login on loopback and through the LAN guard.
			for _, signed := range []bool{false, true} {
				w := get("/assets/licenses-"+lang+".html", signed, 200)
				require.Contains(t, w.Header().Get("Content-Type"), "text/html")
				html := w.Body.String()
				for _, marker := range []string{
					`<html lang="` + lang + `">`, `href="/"`, "default-src 'none'",
					"AdGuard Home", "GNU GENERAL PUBLIC LICENSE", "Apache License",
					"Mozilla Public License Version 2.0", "The Rubik Project Authors",
				} {
					require.True(t, strings.Contains(html, marker), "missing notice marker %q", marker)
				}
				require.False(t, strings.Contains(html, "<script"))
			}
			for _, page := range []string{"/login.html", "/forgot_password.html"} {
				for _, query := range []string{"", "?lang=fr", "?lang=" + lang + "&lang=de", "?next=//invalid.test"} {
					w := get(page+query, false, 302)
					require.Equal(t, page+"?lang="+lang, w.Header().Get("Location"))
				}
				require.NotEmpty(t, get(page+"?lang="+lang, false, 200).Body.String())
			}
			for _, path := range []string{"/", "/index.html?lang=fr"} {
				require.Equal(t, "/login.html?lang="+lang, get(path, false, 302).Header().Get("Location"))
			}
			require.NoError(t, json.Unmarshal(get("/control/profile", true, 200).Body.Bytes(), &profile))
			require.Equal(t, profileJSON{Name: testUsername, Language: lang, Theme: config.Theme}, profile)
			var status statusResponse
			require.NoError(t, json.Unmarshal(get("/control/status", true, 200).Body.Bytes(), &status))
			require.Equal(t, lang, status.Language)
		}
		request("PUT", "/control/profile/update", `{"language":"de","theme":"dark"}`, true, 200)
		require.Equal(t, "fr", config.Language)
		require.Equal(t, ThemeDark, config.Theme)
		require.Equal(t, "en", dgLanguage(""))
	}
}
