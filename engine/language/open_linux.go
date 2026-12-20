// SPDX-License-Identifier: GPL-3.0-only
package home

import (
	"os"
	"syscall"
)

// Android also selects _linux.go. Never follow a link or wait on a FIFO.
func dgOpenLanguage() (*os.File, error) {
	return os.OpenFile(dgLanguageFile, os.O_RDONLY|syscall.O_NOFOLLOW|syscall.O_NONBLOCK|syscall.O_NOCTTY, 0)
}
