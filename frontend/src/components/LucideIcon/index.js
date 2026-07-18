import { h } from 'vue'
import * as LucideIcons from 'lucide-vue-next'

const LucideIcon = {
  name: 'LucideIcon',
  props: {
    name: {
      type: String,
      required: true
    },
    size: {
      type: [Number, String],
      default: 20
    },
    class: {
      type: String,
      default: ''
    },
    color: {
      type: String,
      default: 'currentColor'
    }
  },
  setup(props) {
    return () => {
      const iconComponent = LucideIcons[props.name]
      
      if (!iconComponent) {
        console.warn(`Lucide icon "${props.name}" not found`)
        return null
      }
      
      return h(iconComponent, {
        size: typeof props.size === 'number' ? props.size : parseInt(props.size),
        class: props.class,
        color: props.color
      })
    }
  }
}

export default LucideIcon
