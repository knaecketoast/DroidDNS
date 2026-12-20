// SPDX-License-Identifier: GPL-3.0-only
// Host-test adapter for the Windows test overlay only.
package home

import "os"

func dgOpenLanguage() (*os.File, error) {
	info, err := os.Lstat(dgLanguageFile)
	if err != nil || !info.Mode().IsRegular() {
		return nil, os.ErrInvalid
	}
	return os.Open(dgLanguageFile)
}
