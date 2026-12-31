// urlencode uses Node's Buffer for legacy charsets. Bundle its browser implementation
// lexically into the dependency modules; never supply Node/Buffer globals to plugins.
export { Buffer } from 'buffer';
