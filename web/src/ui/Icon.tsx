import icons from '../../../spec/icons.json'

// Icons only the web layout needs (the phone app has no drawer button).
const extra = { menu: 'M4 6h16M4 12h16M4 18h16' }
const all = { ...icons.icons, ...extra }

export type IconName = keyof typeof all

/** 24×24 stroke icons shared with the Android app (spec/icons.json). Decorative unless labelled. */
export function Icon({ name, size = 20, label }: { name: IconName; size?: number; label?: string }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={2}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden={label ? undefined : true}
      role={label ? 'img' : undefined}
      aria-label={label}
    >
      <path d={all[name]} />
    </svg>
  )
}
