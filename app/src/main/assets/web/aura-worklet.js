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
    this.recBuffersL = [];
    this.recBuffersR = [];
    this.port.onmessage = (e) => {
      if (e.data && e.data.cmd === 'flush') {
        this.port.postMessage({ cmd: 'audioData', l: this.recBuffersL, r: this.recBuffersR });
        this.recBuffersL = [];
        this.recBuffersR = [];
      } else if (e.data && e.data.cmd === 'clear') {
        this.recBuffersL = [];
        this.recBuffersR = [];
      }
    };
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
    const isRec = parameters.recording[0] > 0.5;

    for (let i = 0; i < inL.length; i++) {
      let l = inL[i];
      let r = inR[i];
      if (gateOn) {
        const pk = Math.max(Math.abs(l), Math.abs(r));
        this.gateEnv = pk > this.gateEnv ? 0.99 * this.gateEnv + 0.01 * pk : 0.999 * this.gateEnv + 0.001 * pk;
        const target = this.gateEnv >= threshLin ? 1 : (this.gateEnv <= threshLin * 0.7 ? 0 : this.gateGain);
        this.gateGain += (target - this.gateGain) * 0.01;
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
      outL[i] = this.fastTanh(l * drive) * driveComp * 0.95;
      outR[i] = this.fastTanh(r * drive) * driveComp * 0.95;
    }
    if (isRec) {
      this.recBuffersL.push(new Float32Array(outL));
      this.recBuffersR.push(new Float32Array(outR));
    }
    return true;
  }
}
registerProcessor('aura-bus-processor', AuraBusProcessor);
