import { geoLocationManager } from '@kit.LocationKit'

interface BgGeoFix {
  latitude: number
  longitude: number
  accuracy: number
  altitude: number
  speed: number
  timeStamp: number
}

// Injected via javaScriptOnDocumentStart strictly on the configured sports run origin.
// Foreground calls pass straight through to the native WebView geolocation API;
// pushed WGS-84 fixes only fire while the document is hidden.
export const SPORTS_BG_GEO_SCRIPT: string =
  "(function(){" +
  "if(window.__dzhzBgGeoInstalled)return;" +
  "var geo=navigator&&navigator.geolocation;" +
  "if(!geo||typeof geo.watchPosition!=='function'||typeof geo.clearWatch!=='function')return;" +
  "window.__dzhzBgGeoInstalled=true;" +
  "var origWatch=geo.watchPosition.bind(geo);" +
  "var origClear=geo.clearWatch.bind(geo);" +
  "var watchers=new Map();" +
  "geo.watchPosition=function(success,error,options){" +
  "var id=origWatch(success,error,options);" +
  "if(typeof success==='function')watchers.set(id,success);" +
  "return id;" +
  "};" +
  "geo.clearWatch=function(id){" +
  "watchers.delete(id);" +
  "return origClear(id);" +
  "};" +
  "window.__dzhzBgGeoPush=function(fix){" +
  "if(!document||document.visibilityState==='visible')return false;" +
  "if(!fix||typeof fix.latitude!=='number'||typeof fix.longitude!=='number'||" +
  "!Number.isFinite(fix.latitude)||!Number.isFinite(fix.longitude))return false;" +
  "var pos={" +
  "coords:{" +
  "latitude:fix.latitude," +
  "longitude:fix.longitude," +
  "accuracy:typeof fix.accuracy==='number'&&Number.isFinite(fix.accuracy)?fix.accuracy:0," +
  "altitude:typeof fix.altitude==='number'&&Number.isFinite(fix.altitude)?fix.altitude:null," +
  "altitudeAccuracy:null," +
  "heading:null," +
  "speed:typeof fix.speed==='number'&&Number.isFinite(fix.speed)?fix.speed:null" +
  "}," +
  "timestamp:typeof fix.timeStamp==='number'&&Number.isFinite(fix.timeStamp)?fix.timeStamp:Date.now()" +
  "};" +
  "var delivered=false;" +
  "watchers.forEach(function(cb){try{cb(pos);delivered=true;}catch(_){}});" +
  "return delivered;" +
  "};" +
  "})();"

// Bridges real system WGS-84 location updates into the active run page only while
// hidden and holding an authorized run lease. Never stores or logs coordinates.
export class SportsBgLocationBridge {
  private listening: boolean = false
  private cb?: (location: geoLocationManager.Location) => void

  start(isAllowed: () => boolean, push: (script: string) => void): void {
    if (this.listening) return
    if (!isAllowed()) return
    const cb = (location: geoLocationManager.Location): void => {
      if (cb !== this.cb) {
        try { geoLocationManager.off('locationChange', cb) } catch (_) {}
        return
      }
      if (!this.listening || !isAllowed()) {
        this.stop()
        return
      }
      if (!location || location.isFromMock === true) return
      const lat = location.latitude
      const lon = location.longitude
      if (typeof lat !== 'number' || typeof lon !== 'number' ||
        !Number.isFinite(lat) || !Number.isFinite(lon) ||
        lat < -90 || lat > 90 || lon < -180 || lon > 180) return
      const fix: BgGeoFix = {
        latitude: lat,
        longitude: lon,
        accuracy: typeof location.accuracy === 'number' && Number.isFinite(location.accuracy) ? location.accuracy : 0,
        altitude: typeof location.altitude === 'number' && Number.isFinite(location.altitude) ? location.altitude : 0,
        speed: typeof location.speed === 'number' && Number.isFinite(location.speed) ? location.speed : 0,
        timeStamp: typeof location.timeStamp === 'number' && Number.isFinite(location.timeStamp) ? location.timeStamp : Date.now(),
      }
      try {
        push('window.__dzhzBgGeoPush&&window.__dzhzBgGeoPush(' + JSON.stringify(fix) + ')')
      } catch (_) {}
    }
    const request: geoLocationManager.LocationRequest = {
      priority: geoLocationManager.LocationRequestPriority.ACCURACY,
      scenario: geoLocationManager.LocationRequestScenario.TRAJECTORY_TRACKING,
      timeInterval: 1,
      distanceInterval: 0,
    }
    this.cb = cb
    this.listening = true
    try {
      geoLocationManager.on('locationChange', request, cb)
    } catch (_) {
      if (this.cb === cb) {
        this.cb = undefined
        this.listening = false
      }
    }
  }

  stop(): void {
    const cb = this.cb
    const wasListening = this.listening
    this.listening = false
    this.cb = undefined
    if (wasListening && cb) {
      try {
        geoLocationManager.off('locationChange', cb)
      } catch (_) {}
    }
  }
}
