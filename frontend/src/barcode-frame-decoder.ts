import {BarcodeFormat,BinaryBitmap,DecodeHintType,HybridBinarizer,MultiFormatReader,RGBLuminanceSource} from '@zxing/library';

/** Decode only inventory-relevant formats. Video frames and images stay in this browser. */
export function createBarcodeFrameDecoder(){
  const reader=new MultiFormatReader();
  const hints=new Map<DecodeHintType,BarcodeFormat[]>([[DecodeHintType.POSSIBLE_FORMATS,[
    BarcodeFormat.EAN_8,BarcodeFormat.EAN_13,BarcodeFormat.UPC_A,BarcodeFormat.UPC_E,
    BarcodeFormat.CODE_39,BarcodeFormat.CODE_93,BarcodeFormat.CODE_128,BarcodeFormat.ITF,
    BarcodeFormat.CODABAR,BarcodeFormat.QR_CODE,BarcodeFormat.DATA_MATRIX,
  ]]]);
  reader.setHints(hints);
  const canvas=document.createElement('canvas');
  const context=canvas.getContext('2d',{willReadFrequently:true});
  if(!context)throw new Error('This browser cannot read camera frames.');
  return (video:HTMLVideoElement):string|null=>{
    if(video.readyState<2||!video.videoWidth||!video.videoHeight)return null;
    const ratio=Math.min(1,960/Math.max(video.videoWidth,video.videoHeight));
    const width=Math.max(1,Math.round(video.videoWidth*ratio)),height=Math.max(1,Math.round(video.videoHeight*ratio));
    if(canvas.width!==width||canvas.height!==height){canvas.width=width;canvas.height=height;}
    context.drawImage(video,0,0,width,height);
    const rgba=context.getImageData(0,0,width,height).data;
    const gray=new Uint8ClampedArray(width*height);
    for(let p=0,offset=0;p<gray.length;p++,offset+=4)
      gray[p]=(rgba[offset]*306+rgba[offset+1]*601+rgba[offset+2]*117+512)>>10;
    try {
      return reader.decodeWithState(new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(gray,width,height)))).getText();
    } catch {
      // Most camera frames do not contain a complete barcode. Keep scanning until stopped or timed out.
      return null;
    }
  };
}
