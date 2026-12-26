import { leafletCss, leafletJs } from "./vendor";
import { outline } from "./outline";

/** El HTML solo incluye código empaquetado y el contorno del IGN. Los datos se transfieren por mensaje. */
export function mapDocument(channel: string, picking: boolean) {
  return `<!doctype html>
<html lang="es"><head><meta charset="utf-8">
<meta name="referrer" content="strict-origin-when-cross-origin">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data: https://tile.openstreetmap.org">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Mapa de Málaga</title><style>
${leafletCss}
html,body,#map{height:100%;margin:0;font:14px system-ui,sans-serif}
#map{background:#dfedf7}
.up-grid{position:absolute;inset:0;pointer-events:none;z-index:410;overflow:hidden}
.up-grid span{position:absolute;box-sizing:border-box;font:600 11px system-ui;font-variant-numeric:tabular-nums;color:#4e6580;text-shadow:0 0 3px white}
.up-grid .latitude{width:100%;border-top:1px solid #6e92b22e;text-align:right;padding:3px 6px}
.up-grid .longitude{height:100%;border-left:1px solid #6e92b22e;padding:5px 4px}
#map:focus-visible{outline:3px solid #124dc5;outline-offset:-3px}
.leaflet-container a:focus-visible,.leaflet-marker-icon:focus-visible{outline:3px solid #10294a;outline-offset:2px}
.leaflet-bar{border:1px solid #b7c8df!important;overflow:hidden;border-radius:10px!important;box-shadow:0 2px 6px #10294a1f}
.leaflet-control-zoom a{min-width:44px;min-height:44px;line-height:44px!important;color:#10294a}
.leaflet-control-attribution{font-size:11px;background:white}
.leaflet-control-scale-line{border-color:#526783}
.up-count,.up-point,.up-pin{display:flex;align-items:center;justify-content:center;box-sizing:border-box}
.up-count,.up-point::after,.up-pin::after{border:3px solid white;box-shadow:0 2px 6px #10294a55;border-radius:50%}
.up-count{background:#124dc5;color:white;font:750 14px system-ui}
.up-point::after,.up-pin::after{content:"";height:16px;width:16px;background:#102e53}
.up-point.exact::after{background:#086a57}
.up-point.approx::after{border-radius:4px;transform:rotate(45deg);background:#7047ae}
.up-pin::after{height:20px;width:20px;background:#c44514;box-shadow:0 0 0 9px #ff996b77,0 1px 5px #10294a80}
.up-count:hover{background:#0d2a4d}
.up-point[aria-pressed=true]::after{box-shadow:0 0 0 4px #102e53,0 0 0 10px #124dc538}
.leaflet-tooltip{max-width:230px;white-space:normal;overflow-wrap:anywhere}
</style></head>
<body><div id="map" role="region" aria-label="Mapa interactivo de la provincia de Málaga"></div>
<script>${leafletJs}</script>
<script>
const channel=${JSON.stringify(channel).replace(/</g, "\\u003c")};
const native=!!window.ReactNativeWebView;
const send=(type,payload)=>{
  const data={channel,type,payload};
  if(native)window.ReactNativeWebView.postMessage(JSON.stringify(data));
  else parent.postMessage(data,location.origin==='null'?'*':location.origin);
};
const map=L.map('map',{
  zoomControl:false,zoomSnap:0.1,minZoom:6,maxZoom:22,zoomAnimation:false,fadeAnimation:false,markerZoomAnimation:false,
  scrollWheelZoom:false,keyboard:true,worldCopyJump:false,attributionControl:false
}).setView([36.81,-4.68],8);
map.on('focus',()=>map.scrollWheelZoom.enable()).on('blur',()=>map.scrollWheelZoom.disable());
L.control.zoom({zoomInTitle:'Acercar',zoomOutTitle:'Alejar'}).addTo(map);
L.control.scale({imperial:false,position:'bottomleft'}).addTo(map);
L.control.attribution({prefix:false}).addTo(map);
const boundary=L.polygon(${JSON.stringify(outline)},{interactive:false,color:'#6e92b2',weight:1.75,fillColor:'#ffffff',fillOpacity:0.87,smoothFactor:0.65}).addTo(map);
const tiles=L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png',{
  maxNativeZoom:19,maxZoom:22,keepBuffer:0,updateWhenIdle:true,noWrap:true,
  attribution:'© <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap</a>'
}).on('tileerror',()=>send('tileerror'));
// Retícula de referencia para orientar el punto sin enviar la zona a ningún proveedor.
const grid=document.createElement('div');
grid.className='up-grid';
grid.setAttribute('aria-hidden','true');
map.getContainer().appendChild(grid);
function graduations(){
  grid.replaceChildren();
  if(map.hasLayer(tiles))return;
  const b=map.getBounds(),size=map.getSize();
  function axis(min,max,pixels,horizontal){
    if(!pixels||max<=min)return;
    const ideal=(max-min)*(horizontal?90:108)/pixels;
    const scale=10**Math.floor(Math.log10(ideal));
    const step=[1,2,5,10].find(d=>d*scale>=ideal)*scale;
    const precision=Math.min(7,Math.max(0,-Math.floor(Math.log10(step))));
    for(let n=Math.ceil(min/step);n<=Math.floor(max/step);n++){
      const value=n*step;
      const pos=horizontal?map.latLngToContainerPoint([value,0]).y:map.latLngToContainerPoint([0,value]).x;
      const label=document.createElement('span');
      label.className=horizontal?'latitude':'longitude';
      label.style[horizontal?'top':'left']=pos+'px';
      const visible=horizontal?pos>25&&pos<pixels-28:pos>60&&pos<pixels-85;
      if(visible)label.textContent=Math.abs(value).toFixed(precision)+'° '+(horizontal?(value>=0?'N':'S'):(value>=0?'E':'O'));
      grid.appendChild(label);
    }
  }
  axis(b.getWest(),b.getEast(),size.x,false);
  axis(b.getSouth(),b.getNorth(),size.y,true);
}
map.on('move',graduations);
function streets(enabled){
  if(enabled){boundary.setStyle({fillOpacity:0});if(!map.hasLayer(tiles))tiles.addTo(map)}
  else{if(map.hasLayer(tiles))map.removeLayer(tiles);boundary.setStyle({fillOpacity:0.87})}
  graduations();
}
const layer=L.layerGroup().addTo(map);
let selected;
function pin(coords){
  if(selected)map.removeLayer(selected);
  if(!coords)return;
  selected=L.marker([coords.latitude,coords.longitude],{
    icon:L.divIcon({className:'up-pin',iconSize:[44,44]}),title:'Punto elegido',interactive:false,keyboard:false
  }).addTo(map);
}
function viewport(){
  const b=map.getBounds();
  send('viewport',{minLat:Math.max(-90,b.getSouth()),minLon:Math.max(-180,b.getWest()),maxLat:Math.min(90,b.getNorth()),maxLon:Math.min(180,b.getEast()),zoom:map.getZoom()});
}
const points=new Map();
let active;
function highlight(id){
  const set=(key,pressed)=>{
    const marker=points.get(key);
    if(!marker)return;
    marker.getElement().setAttribute('aria-pressed',String(pressed));
    marker.setZIndexOffset(pressed?2000:0);
  };
  set(active,false);
  active=id;
  set(id,true);
}
function markers(items){
  points.clear();
  layer.clearLayers();
  // Solo se desplaza la etiqueta de los grupos. La línea señala la posición enviada por el servidor.
  const occupied=items.filter(item=>item.count===undefined).map(item=>map.latLngToContainerPoint([item.latitude,item.longitude]));
  const size=map.getSize();
  function anchor(coords){
    const p=map.latLngToContainerPoint(coords);
    for(const radius of [0,50,94]){
      const slots=radius?radius===50?6:12:1;
      for(let i=0;i<slots;i++){
        const angle=i*2*Math.PI/slots;
        const dx=Math.round(radius*Math.cos(angle)),dy=Math.round(radius*Math.sin(angle));
        const x=p.x+dx,y=p.y+dy;
        if(x<22||y<22||x>size.x-22||y>size.y-22||x<80&&y<120)continue;
        if(occupied.some(point=>(point.x-x)**2+(point.y-y)**2<47**2))continue;
        occupied.push({x,y});
        if(radius){
          const style={interactive:false,color:'#124dc5',weight:2};
          L.polyline([coords,map.containerPointToLatLng([x,y])],style).addTo(layer);
          L.circleMarker(coords,{...style,radius:4,fillOpacity:1}).addTo(layer);
        }
        return [22-dx,22-dy];
      }
    }
    return [22,22];
  }
  items.forEach(item=>{
    const group=item.count!==undefined;
    const label=group?String(item.count)+' incidencias':item.title;
    const coords=[item.latitude,item.longitude];
    const icon=L.divIcon({
      iconAnchor:group?anchor(coords):[22,22],
      className:group?'up-count':item.exact?'up-point exact':'up-point approx',
      html:group?String(Number(item.count)):'',iconSize:[44,44]
    });
    const marker=L.marker(coords,{icon,title:label,alt:label,keyboard:true,autoPanOnFocus:false});
    marker.addTo(layer).on('click',()=>send('select',item.id));
    const element=marker.getElement();
    element.setAttribute('aria-label',group?'Acercar al grupo de '+label:label);
    element.tabIndex=items.length>20?-1:0;
    element.addEventListener('keydown',e=>{
      if(e.key==='Enter'||e.key===' '){e.preventDefault();e.stopPropagation();send('select',item.id)}
    });
    if(!group){
      points.set(item.id,marker);
      element.setAttribute('aria-pressed','false');
      const text=document.createElement('span');text.textContent=label;marker.bindTooltip(text);
    }
  });
  highlight(active);
}
let overview=false;
function fit(){
  map.fitBounds(boundary.getBounds(),{padding:[9,9],maxZoom:9,animate:false});
  overview=true;
}
map.on('movestart',()=>{overview=false});
function receive(event){
  if(!native&&event.source!==parent)return;
  let d=event.data;
  try{if(typeof d==='string')d=JSON.parse(d)}catch{return}
  if(!d||d.channel!==channel)return;
  const v=d.payload;
  if(d.type==='items')markers(v);
  if(d.type==='highlight')highlight(v);
  if(d.type==='pin')pin(v);
  if(d.type==='streets')streets(v);
  if(d.type==='focus'){
    if(v.zoom===8&&v.latitude===36.81&&v.longitude===-4.68)fit();
    else map.setView([v.latitude,v.longitude],v.zoom,{animate:false});
    viewport();
  }
}
window.addEventListener('message',receive);
document.addEventListener('message',receive);
map.on('moveend',viewport);
if(window.ResizeObserver)new ResizeObserver(()=>{const refit=overview;map.invalidateSize({animate:false});if(refit)fit();viewport()}).observe(document.getElementById('map'));
${picking ? "map.on('click',e=>{const coords={latitude:e.latlng.lat,longitude:e.latlng.lng};pin(coords);send('pick',coords)});" : ""}
map.whenReady(()=>{send('ready');viewport()});
</script></body></html>`;
}
