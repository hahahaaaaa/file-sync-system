/** @type {import('tailwindcss').Config} */
// Geist / Vercel design tokens — see DESIGN.md
export default {
  content: ['./index.html', './src/**/*.{vue,js,ts,jsx,tsx}'],
  theme: {
    extend: {
      // 断点唯一口径：移动端 = ≤768px（useIsMobile 的 max-width:768px），桌面端 = ≥769px。
      // 默认 md:768px 会在正好 768px（iPad 竖屏）造成「桌面内边距 + 移动导航」混搭，故抬到 769。
      screens: {
        sm: '640px',
        md: '769px',
        lg: '1024px',
        xl: '1280px',
        '2xl': '1536px'
      },
      colors: {
        // Neutral scale (DESIGN.md §2)
        gray: {
          50: '#fafafa',
          100: '#ebebeb',
          200: '#e5e5e5',
          300: '#d4d4d4',
          400: '#808080',
          500: '#666666',
          600: '#4d4d4d',
          700: '#404040',
          800: '#262626',
          900: '#171717'
        },
        vercel: {
          black: '#171717',
          white: '#ffffff'
        },
        // Interactive
        link: {
          DEFAULT: '#0072f5',
          hover: '#005cc8'
        },
        focus: 'hsla(212, 100%, 48%, 1)',
        badge: {
          blue: { bg: '#ebf5ff', text: '#0068d6' }
        },
        // Workflow accents (functional use only)
        ship: '#ff5b4f',
        develop: '#0a72ef',
        preview: '#de1d8d',
        // Status
        success: { DEFAULT: '#22c55e', light: '#dcfce7', text: '#16a34a' },
        warning: { DEFAULT: '#f59e0b', light: '#fef3c7', text: '#d97706' },
        danger: { DEFAULT: '#ff5b4f', light: '#ffe5e2', text: '#c73f35' },
        info: { DEFAULT: '#0072f5', light: '#dbeafe' }
      },
      borderRadius: {
        sm: '4px',
        DEFAULT: '6px',
        md: '8px',
        lg: '12px',
        pill: '9999px'
      },
      boxShadow: {
        // Shadow-as-border (DESIGN.md §1)
        border: '0px 0px 0px 1px rgba(0, 0, 0, 0.08)',
        'border-light': '0px 0px 0px 1px rgb(235, 235, 235)',
        subtle: 'rgba(0, 0, 0, 0.04) 0px 2px 2px',
        card: 'rgba(0,0,0,0.08) 0px 0px 0px 1px, rgba(0,0,0,0.04) 0px 2px 2px, rgba(0,0,0,0.04) 0px 8px 8px -8px, #fafafa 0px 0px 0px 1px',
        elevated: 'rgba(0,0,0,0.08) 0px 0px 0px 1px, rgba(0,0,0,0.08) 0px 4px 16px',
        dialog: '0px 0px 0px 1px rgba(0, 0, 0, 0.08), 0px 4px 16px rgba(0, 0, 0, 0.08)'
      },
      fontFamily: {
        sans: ["'Geist'", "'Inter'", '-apple-system', 'BlinkMacSystemFont', "'Segoe UI'", 'Roboto', 'sans-serif'],
        mono: ["'Geist Mono'", 'ui-monospace', 'SFMono-Regular', "'SF Mono'", 'Monaco', "'Cascadia Code'", 'Menlo', 'monospace']
      },
      letterSpacing: {
        display: '-2.4px',
        heading: '-1.28px',
        card: '-0.96px',
        tight16: '-0.32px'
      },
      maxWidth: {
        content: '1400px'
      }
    }
  },
  plugins: []
}
