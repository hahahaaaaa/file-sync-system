package browser

import (
	"strings"

	"github.com/playwright-community/playwright-go"
)

type SessionBundle struct {
	SiteCode       string
	ProfileID      string
	UserAgent      string
	AcceptLanguage string
	Timezone       string
	Payload        SessionPayload
}

type SessionPayload struct {
	Cookies []SessionCookie
	Headers map[string]string
}

type SessionCookie struct {
	Name     string
	Value    string
	Domain   string
	Path     string
	Secure   bool
	HTTPOnly bool
	SameSite string
	Expires  float64
}

func ContextOptions(bundle SessionBundle) playwright.BrowserNewContextOptions {
	options := playwright.BrowserNewContextOptions{}
	if bundle.UserAgent != "" {
		options.UserAgent = playwright.String(bundle.UserAgent)
	}
	if bundle.AcceptLanguage != "" {
		options.Locale = playwright.String(normalizeLocale(bundle.AcceptLanguage))
	}
	if bundle.Timezone != "" {
		options.TimezoneId = playwright.String(bundle.Timezone)
	}
	return options
}

func CookieParams(bundle SessionBundle) []playwright.OptionalCookie {
	cookies := make([]playwright.OptionalCookie, 0, len(bundle.Payload.Cookies))
	for _, cookie := range bundle.Payload.Cookies {
		if cookie.Name == "" || cookie.Domain == "" {
			continue
		}
		path := cookie.Path
		if path == "" {
			path = "/"
		}
		sameSite := normalizeSameSite(cookie.SameSite)
		param := playwright.OptionalCookie{
			Name:     cookie.Name,
			Value:    cookie.Value,
			Domain:   playwright.String(normalizeCookieDomain(cookie.Domain)),
			Path:     playwright.String(path),
			Secure:   playwright.Bool(cookie.Secure),
			HttpOnly: playwright.Bool(cookie.HTTPOnly),
			SameSite: sameSite,
		}
		if cookie.Expires > 0 {
			param.Expires = playwright.Float(cookie.Expires)
		}
		cookies = append(cookies, param)
	}
	return cookies
}

func ExtraHTTPHeaders(bundle SessionBundle) map[string]string {
	headers := map[string]string{}
	if bundle.AcceptLanguage != "" {
		headers["Accept-Language"] = bundle.AcceptLanguage
	}
	for key, value := range bundle.Payload.Headers {
		if strings.EqualFold(key, "acceptLanguage") || strings.EqualFold(key, "Accept-Language") {
			headers["Accept-Language"] = value
		}
	}
	if len(headers) == 0 {
		return nil
	}
	return headers
}

func normalizeCookieDomain(domain string) string {
	return strings.TrimSpace(domain)
}

func normalizeSameSite(value string) *playwright.SameSiteAttribute {
	switch strings.ToLower(value) {
	case "strict":
		return playwright.SameSiteAttributeStrict
	case "none":
		return playwright.SameSiteAttributeNone
	default:
		return playwright.SameSiteAttributeLax
	}
}

func normalizeLocale(value string) string {
	first := strings.TrimSpace(strings.Split(value, ",")[0])
	if first == "" {
		return "zh-CN"
	}
	return first
}
