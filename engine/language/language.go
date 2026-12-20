// SPDX-License-Identifier: GPL-3.0-only
// Added to AGH's home package by the Android build overlay.
package home

import (
	"io"
	"net/http"
	"os"
)

const dgLanguageFile = "./droiddns-language"

func dgSupportedLanguage(lang string) bool { return lang == "de" || lang == "en" }

func dgLanguageEnv() string {
	if lang := os.Getenv("DROIDDNS_LANGUAGE"); dgSupportedLanguage(lang) {
		return lang
	}
	return ""
}

// Android replaces the private file atomically. Read a single open descriptor
// per request, outside AGH's config lock. Never persist this value in AGH.
func dgLanguage(original string) string {
	fallback := dgLanguageEnv()
	if fallback == "" {
		return original
	}
	f, err := dgOpenLanguage()
	if err != nil {
		return fallback
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil || !info.Mode().IsRegular() || info.Size() != 2 {
		return fallback
	}
	var b [3]byte
	n, err := io.ReadFull(f, b[:])
	if n != 2 || err != io.ErrUnexpectedEOF || !dgSupportedLanguage(string(b[:2])) {
		return fallback
	}
	return string(b[:2])
}

// Called only after authentication has declined the request. Redirect to a
// fixed same-origin path, never carrying over arbitrary query parameters.
func dgRedirectLanguage(w http.ResponseWriter, r *http.Request) bool {
	if r.Method != http.MethodGet {
		return false
	}
	path := r.URL.Path
	switch path {
	case "/", "/index.html":
		path = "/login.html"
	case "/login.html", "/forgot_password.html":
	default:
		return false
	}
	lang := dgLanguage("")
	if lang == "" {
		return false
	}
	w.Header().Set("Cache-Control", "no-store")
	query := "lang=" + lang
	if r.URL.EscapedPath() == path && r.URL.RawQuery == query {
		return false
	}
	http.Redirect(w, r, path+"?"+query, http.StatusFound)
	return true
}
