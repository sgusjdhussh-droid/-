import { createRuntime } from './runtime.js';
import { loadConfig } from './config.js';
const rt = await createRuntime(loadConfig());
export default rt.server;
