class AuraBusProcessor extends AudioWorkletProcessor {
  static get parameterDescriptors() {
    return [
      { name: 'gateEnabled', defaultValue: 0, minValue: 0, maxValue: 1 },
      { name: 'gateThreshDb', defaultValue: -42, minValue: -60, maxValue: 0 },
      { name: 'drive', defaultValue: 1.08, minValue: 1.0, maxValue: 6.0 },
      { name: 'crushOn', defaultValue: 0, minValue: 0, maxValue: 1 },
      { name: 'crushAmount', defaultValue: 0.35, minValue: 0, maxValue: 1 },
      { name: 'recording', defaultValue: 0, minValue: 0, maxValue: 1 }
    ];
  }
  constructor() {
    super();
    this.gateEnv = 0;
    this.gateGain = 1;
    this.crushCounter = 0;
    this.holdL = 0;
    this.holdR = 0;
    // DC blocker state (eliminates asymmetry clicks from drive/waveshaper)
    this.dcX1L = 0; this.dcY1L = 0;
    this.dcX1R = 0; this.dcY1R = 0;
    // Click-free pooled recording (reduces allocations by 32x)
    this.chunkSize = 4096;
    this.recBufL = new Float32Array(this.chunkSize);
    this.recBufR = new Float32Array(this.chunkSize);
    this.recPos = 0;
    this.recState = 'idle'; // idle | active | fadingOut
    this.recFade = 0;
    this.recFadeStepIn = 1 / Math.max(64, Math.round(sampleRate * 0.006));
    this.recFadeStepOut = 1 / Math.max(64, Math.round(sampleRate * 0.010));
    this.port.onmessage = (e) => {
      const cmd = e.data && e.data.cmd;
      if (cmd === 'start') {
        this.recPos = 0;
        this.recFade = 0;
        this.recState = 'active';
      } else if (cmd === 'stop' || cmd === 'flush') {
        if (this.recState === 'active') {
          this.recState = 'fadingOut';
        } else if (this.recState === 'idle') {
          this._flushChunk(true);
        }
      } else if (cmd === 'clear') {
        this.recPos = 0;
        this.recFade = 0;
        this.recState = 'idle';
      }
    };
  }
  _flushChunk(isDone) {
    if (this.recPos > 0) {
      const outL = this.recBufL.subarray(0, this.recPos);
      const outR = this.recBufR.subarray(0, this.recPos);
      // Copy slice if partial so transferred buffer matches exact length
      const sendL = this.recPos === this.chunkSize ? this.recBufL : new Float32Array(outL);
      const sendR = this.recPos === this.chunkSize ? this.recBufR : new Float32Array(outR);
      this.port.postMessage({ cmd: 'chunk', l: sendL, r: sendR }, [sendL.buffer, sendR.buffer]);
      if (this.recPos === this.chunkSize) {
        this.recBufL = new Float32Array(this.chunkSize);
        this.recBufR = new Float32Array(this.chunkSize);
      }
      this.recPos = 0;
    }
    if (isDone) {
      this.port.postMessage({ cmd: 'done' });
    }
  }
  fastTanh(x) {
    if (x < -3) return -1;
    if (x > 3) return 1;
    const x2 = x * x;
    return x * (27 + x2) / (27 + 9 * x2);
  }
  process(inputs, outputs, parameters) {
    const inp = inputs[0];
    const out = outputs[0];
    if (!inp || !inp[0] || !out || !out[0]) return true;
    const inL = inp[0];
    const inR = inp[1] || inp[0];
    const outL = out[0];
    const outR = out[1] || out[0];
    const gateOn = parameters.gateEnabled[0] > 0.5;
    const threshLin = Math.pow(10, parameters.gateThreshDb[0] / 20);
    const drive = parameters.drive[0];
    const driveComp = 1 / (1 + (drive - 1) * 0.25);
    const crushOn = parameters.crushOn[0] > 0.5;
    const crushAmt = parameters.crushAmount[0];
    const stepHold = 1 + crushAmt * 14;
    const levels = Math.pow(2, 12 - crushAmt * 8.5);
    const invLevels = 1 / levels;
    const paramRec = parameters.recording[0] > 0.5;

    // Fallback sync if caller only toggles AudioParam 'recording'
    if (paramRec && this.recState === 'idle') {
      this.recPos = 0;
      this.recFade = 0;
      this.recState = 'active';
    } else if (!paramRec && this.recState === 'active') {
      this.recState = 'fadingOut';
    }

    for (let i = 0; i < inL.length; i++) {
      let l = inL[i];
      let r = inR[i];
      if (!Number.isFinite(l)) l = 0;
      if (!Number.isFinite(r)) r = 0;
      if (gateOn) {
        const pk = Math.max(Math.abs(l), Math.abs(r));
        this.gateEnv = pk > this.gateEnv ? 0.99 * this.gateEnv + 0.01 * pk : 0.999 * this.gateEnv + 0.001 * pk;
        const target = this.gateEnv >= threshLin ? 1 : (this.gateEnv <= threshLin * 0.7 ? 0 : this.gateGain);
        this.gateGain += (target - this.gateGain) * 0.006;
        l *= this.gateGain;
        r *= this.gateGain;
      }
      if (crushOn && crushAmt > 0.02) {
        this.crushCounter += 1;
        if (this.crushCounter >= stepHold) {
          this.crushCounter -= stepHold;
          this.holdL = Math.round(l * levels) * invLevels;
          this.holdR = Math.round(r * levels) * invLevels;
        }
        l = this.holdL;
        r = this.holdR;
      }
      let ol = this.fastTanh(l * drive) * driveComp * 0.95;
      let or = this.fastTanh(r * drive) * driveComp * 0.95;
      // 1-pole DC blocker (~5 Hz) prevents DC offset pops
      const yL = ol - this.dcX1L + 0.9992 * this.dcY1L; this.dcX1L = ol; this.dcY1L = yL;
      const yR = or - this.dcX1R + 0.9992 * this.dcY1R; this.dcX1R = or; this.dcY1R = yR;
      outL[i] = yL;
      outR[i] = yR;

      if (this.recState !== 'idle') {
        if (this.recState === 'active') {
          this.recFade = Math.min(1, this.recFade + this.recFadeStepIn);
        } else if (this.recState === 'fadingOut') {
          this.recFade = Math.max(0, this.recFade - this.recFadeStepOut);
        }
        this.recBufL[this.recPos] = yL * this.recFade;
        this.recBufR[this.recPos] = yR * this.recFade;
        this.recPos++;
        if (this.recPos >= this.chunkSize) {
          this._flushChunk(false);
        }
        if (this.recState === 'fadingOut' && this.recFade <= 0) {
          this._flushChunk(true);
          this.recState = 'idle';
        }
      }
    }
    return true;
  }
}
registerProcessor('aura-bus-processor', AuraBusProcessor);
