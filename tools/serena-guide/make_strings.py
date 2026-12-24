#!/usr/bin/env python3
"""Writes guide-core's strings.xml in the five languages from one table, so nothing is missing in any of them.
Tagalog and Cebuano are separate columns on purpose: never copy one into the other.
Run: python3 tools/serena-guide/make_strings.py"""
import os
from xml.sax.saxutils import escape
LANGS = ["ja", "en", "tl", "ceb", "es"]
THINGS = """
PERSON|人|person|tao|tawo|persona
BICYCLE|自転車|bicycle|bisikleta|bisikleta|bicicleta
MOTORCYCLE|バイク|motorcycle|motorsiklo|motorsiklo|motocicleta
CAR|車|car|kotse|awto|coche
BUS|バス|bus|bus|bus|autobús
TRUCK|トラック|truck|trak|trak|camión
TRAIN|電車|train|tren|tren|tren
WHEELCHAIR|車いす|wheelchair|wheelchair|wheelchair|silla de ruedas
DOG|犬|dog|aso|iro|perro
CAT|猫|cat|pusa|iring|gato
BIRD|鳥|bird|ibon|langgam|pájaro
ANIMAL|動物|animal|hayop|mananap|animal
STAIRS|階段|stairs|hagdan|hagdanan|escaleras
PLATFORM|駅のホーム|train platform|plataporma ng tren|plataporma sa tren|andén
RAILWAY|線路|railway tracks|riles ng tren|riles sa tren|vías del tren
WATER|水面|water|tubig|katubigan|agua
ROAD|車道|road|kalsada|karsada|calzada
DOOR|ドア|door|pinto|pultahan|puerta
POLE|柱か街灯|pole or street light|poste|poste sa suga|poste o farola
BIN|ごみ箱|waste bin|basurahan|basurahan|cubo de basura
LADDER|はしご|ladder|hagdang nabubuhat|hagdan nga mabitbit|escalera de mano
FIRE_HYDRANT|消火栓|fire hydrant|fire hydrant|fire hydrant|boca de incendios
PARKING_METER|駐車メーター|parking meter|metro ng paradahan|metro sa parkinganan|parquímetro
BENCH|ベンチ|bench|bangko|bangko|banco
CHAIR|椅子|chair|upuan|lingkoranan|silla
SOFA|ソファー|sofa|sopa|sopa|sofá
BED|ベッド|bed|kama|katre|cama
TABLE|テーブル|table|mesa|lamesa|mesa
PLANT|植物|plant|halaman|tanom|planta
REFRIGERATOR|冷蔵庫|refrigerator|refrigerator|refrigerator|nevera
TOILET|トイレの便器|toilet|inidoro|inidoro|inodoro
SUITCASE|スーツケース|suitcase|maleta|maleta|maleta
FENCE|柵か手すり|fence or railing|bakod|koral|valla o barandilla
WALL|壁|wall|dingding|bungbong|pared
TREE|木|tree|puno|punoan sa kahoy|árbol
PAVEMENT|歩道|pavement|bangketa|sidewalk|acera
WINDOW|窓|window|bintana|bentana|ventana
SHELF|棚|shelf|istante|estante|estantería
COUNTER|カウンター|counter|counter|counter|mostrador
CABINET|戸棚|cabinet|kabinet|aparador|armario
CURTAIN|カーテン|curtain|kurtina|tabil|cortina
MIRROR|鏡|mirror|salamin|samin|espejo
LIGHT|照明|lamp|ilaw|suga|lámpara
BUILDING|建物|building|gusali|tinukod nga bilding|edificio
BRIDGE|橋|bridge|tulay|taytayan|puente
TENT|テント|tent|tolda|tolda|tienda de campaña
GRASS|草地|grass|damuhan|balili|césped
SAND|砂地|sand|buhangin|balas|arena
SNOW|雪|snow|niyebe|niyebe|nieve
GRAVEL|砂利|gravel|graba|graba|grava
TRAFFIC_LIGHT|信号機|traffic light|ilaw-trapiko|suga sa trapiko|semáforo
STOP_SIGN|止まれの標識|stop sign|karatulang huminto|karatula nga hunong|señal de stop
BOAT|船|boat|bangka|sakayan|barco
AIRPLANE|飛行機|airplane|eroplano|ayroplano|avión
BACKPACK|リュック|backpack|backpack|backpack|mochila
BAG|かばん|bag|bag|bag|bolso
UMBRELLA|傘|umbrella|payong|payong|paraguas
BALL|ボール|ball|bola|bola|pelota
SPORTS_GOODS|スポーツ用品|sports equipment|gamit sa isports|gamit sa dula|artículo deportivo
BOTTLE|瓶かペットボトル|bottle|bote|botelya|botella
CUP|コップ|cup or glass|baso o tasa|baso o tasa|vaso o taza
CUTLERY|食器の小物|cutlery|kubyertos|kubyertos|cubierto
BOWL|お椀|bowl|mangkok|panaksan|cuenco
FOOD|食べ物|food|pagkain|pagkaon|comida
TV|テレビか画面|TV or screen|TV o screen|TV o screen|televisor o pantalla
LAPTOP|ノートパソコン|laptop|laptop|laptop|portátil
MOUSE|マウス|computer mouse|mouse ng computer|mouse sa computer|ratón de ordenador
REMOTE|リモコン|remote control|remote control|remote control|mando a distancia
KEYBOARD|キーボード|keyboard|keyboard|keyboard|teclado
PHONE|携帯電話|phone|cellphone|cellphone|teléfono móvil
MICROWAVE|電子レンジ|microwave oven|microwave|microwave|microondas
OVEN|オーブン|oven|oven|hudno|horno
TOASTER|トースター|toaster|toaster|toaster|tostadora
SINK|流し|sink|lababo|lababo|lavabo
BOOK|本|book|aklat|libro|libro
CLOCK|時計|clock|orasan|relo|reloj
VASE|花瓶|vase|plorera|plorera|jarrón
TOY|おもちゃ|toy|laruan|dulaan|juguete
SCISSORS|はさみ|scissors|gunting|gunting|tijeras
HAIR_DRYER|ドライヤー|hair dryer|hair dryer|hair dryer|secador de pelo
TOOTHBRUSH|歯ブラシ|toothbrush|sipilyo|sipilyo|cepillo de dientes
TEXT|文字|writing|nakasulat|sinulat|texto
"""
ARRAYS = {
 # Order of the Direction enum. No clock positions (PROJECT_POLICY.md).
 "guide_directions": dict(
  ja=["正面","右前","右","右後ろ","後ろ","左後ろ","左","左前"],
  en=["ahead","ahead on the right","on the right","behind on the right","behind","behind on the left","on the left","ahead on the left"],
  tl=["sa harap","sa harap, pakanan","sa kanan","sa likod, pakanan","sa likod","sa likod, pakaliwa","sa kaliwa","sa harap, pakaliwa"],
  ceb=["sa atubangan","sa atubangan, dapit sa tuo","sa tuo","sa luyo, dapit sa tuo","sa luyo","sa luyo, dapit sa wala","sa wala","sa atubangan, dapit sa wala"],
  es=["delante","delante a la derecha","a la derecha","detrás a la derecha","detrás","detrás a la izquierda","a la izquierda","delante a la izquierda"]),
 "guide_nearness": dict(
  ja=["すぐそば","近く","少し先","遠く"], en=["very close","near","a little way off","far"],
  tl=["napakalapit","malapit","medyo malayo","malayo"], ceb=["duol kaayo","duol","medyo layo","layo"],
  es=["muy cerca","cerca","un poco lejos","lejos"]),
 # Side enum: front, right, behind, left.
 "guide_sides": dict(ja=["前","右","後ろ","左"], en=["Ahead","Right","Behind","Left"], tl=["Harap","Kanan","Likod","Kaliwa"],
  ceb=["Atubangan","Tuo","Luyo","Wala"], es=["Delante","Derecha","Detrás","Izquierda"]),
 "guide_levels": dict(
  ja=["人だけ","人と背景ひとこと","大事なものだけ","全部"], en=["People only","People and a word about the background","Important things only","Everything"],
  tl=["Mga tao lang","Mga tao at maikling sabi tungkol sa paligid","Mahahalagang bagay lang","Lahat"],
  ceb=["Mga tawo lang","Mga tawo ug mubo nga sulti bahin sa palibot","Importante nga mga butang lang","Tanan"],
  es=["Solo personas","Personas y una palabra sobre el fondo","Solo lo importante","Todo"]),
 # Framing enum.
 "guide_framing": dict(
  ja=["パネル全体が映っています。","文字が見つかりません。パネルにカメラを向けて、20センチから30センチほど離してください。","文字が小さすぎます。もう少し近づけてください。","もう少し左へ動かしてください。","もう少し右へ動かしてください。","もう少し上へ動かしてください。","もう少し下へ動かしてください。","もう少し離してください。"],
  en=["The whole panel is in view.","No writing found. Point the camera at the panel, about 20 to 30 centimetres away.","The writing is too small. Move a little closer.","Move the phone a little to the left.","Move the phone a little to the right.","Move the phone a little up.","Move the phone a little down.","Move the phone a little back."],
  tl=["Nakikita ang buong panel.","Walang nakitang sulat. Itutok ang kamera sa panel, mga 20 hanggang 30 sentimetro ang layo.","Masyadong maliit ang sulat. Ilapit nang kaunti.","Igalaw ang telepono nang kaunti pakaliwa.","Igalaw ang telepono nang kaunti pakanan.","Itaas nang kaunti ang telepono.","Ibaba nang kaunti ang telepono.","Ilayo nang kaunti ang telepono."],
  ceb=["Makita ang tibuok panel.","Walay nakit-an nga sinulat. Itutok ang kamera sa panel, mga 20 ngadto sa 30 ka sentimetro ang gilay-on.","Gamay ra kaayo ang sinulat. Paduola og gamay.","Ibalhin ang telepono og gamay sa wala.","Ibalhin ang telepono og gamay sa tuo.","Ipataas og gamay ang telepono.","Ipaubos og gamay ang telepono.","Palayoa og gamay ang telepono."],
  es=["Se ve todo el panel.","No se encontró texto. Apunta la cámara al panel, a unos 20 o 30 centímetros.","El texto es demasiado pequeño. Acércate un poco.","Mueve el teléfono un poco a la izquierda.","Mueve el teléfono un poco a la derecha.","Mueve el teléfono un poco hacia arriba.","Mueve el teléfono un poco hacia abajo.","Aleja un poco el teléfono."]),
 # GuideNotice enum.
 "guide_notices": dict(
  ja=["案内を始めました。前のカメラで見ています。","案内を始めました。前と後ろの両方のカメラで見ています。後ろは、体で隠れるところが見えません。",
   "カメラを使う許可がありません。","ほかのアプリがカメラを使い始めたので、案内を止めました。","カメラが動きません。案内を止めました。",
   "カメラの映像が届いていません。今は何も見えていません。","カメラの映像が戻りました。","暗くて、よく見えていません。","カメラがふさがっているようです。今は見えていません。",
   "カメラが下を向いています。スマホを立ててください。","カメラが上を向いています。スマホを立ててください。",
   "スマホが温かくなってきたので、見る回数を減らします。","スマホが熱くなっています。案内がかなり遅くなります。止めて休ませてください。","スマホが冷めたので、いつもの速さに戻します。",
   "見分けるためのデータがまだ入っていません。","見分けるためのデータが壊れているようです。もう一度ダウンロードしてください。"],
  en=["Guide started. Looking with the back camera.","Guide started. Looking with both cameras. What your body hides behind you cannot be seen.",
   "There is no permission to use the camera.","Another app started using the camera, so the guide stopped.","The camera does not work. The guide stopped.",
   "No pictures are coming from the camera. Nothing is seen right now.","The camera pictures are back.","It is too dark to see well.","The camera seems to be covered. Nothing is seen right now.",
   "The camera points down. Hold the phone upright.","The camera points up. Hold the phone upright.",
   "The phone is getting warm, so the guide looks less often.","The phone is hot. The guide is much slower now. Please stop and let it rest.","The phone cooled down. Back to normal speed.",
   "The recognition data is not on this phone yet.","The recognition data seems to be damaged. Please download it again."],
  tl=["Nagsimula na ang gabay. Tumitingin gamit ang kamera sa likod ng telepono.","Nagsimula na ang gabay. Tumitingin gamit ang dalawang kamera. Hindi nakikita sa likuran ang natatakpan ng iyong katawan.",
   "Walang pahintulot na gamitin ang kamera.","May ibang app na gumamit ng kamera, kaya huminto ang gabay.","Hindi gumagana ang kamera. Huminto ang gabay.",
   "Walang dumarating na larawan mula sa kamera. Wala itong nakikita ngayon.","Bumalik na ang larawan ng kamera.","Masyadong madilim, hindi makakita nang maayos.","Mukhang natatakpan ang kamera. Wala itong nakikita ngayon.",
   "Nakaturo pababa ang kamera. Itayo ang telepono.","Nakaturo pataas ang kamera. Itayo ang telepono.",
   "Umiinit na ang telepono, kaya babawasan ang pagtingin.","Mainit ang telepono. Babagal nang husto ang gabay. Itigil muna at ipahinga ito.","Lumamig na ang telepono. Balik sa karaniwang bilis.",
   "Wala pa sa teleponong ito ang data sa pagkilala.","Mukhang sira ang data sa pagkilala. Paki-download muli."],
  ceb=["Nagsugod na ang giya. Nagtan-aw gamit ang kamera sa luyo sa telepono.","Nagsugod na ang giya. Nagtan-aw gamit ang duha ka kamera. Dili makita sa imong luyo ang natabonan sa imong lawas.",
   "Walay pagtugot sa paggamit sa kamera.","Adunay laing app nga migamit sa kamera, mao nga mihunong ang giya.","Dili moandar ang kamera. Mihunong ang giya.",
   "Walay hulagway nga miabot gikan sa kamera. Wala kini makakita karon.","Mibalik na ang hulagway sa kamera.","Ngitngit kaayo, dili kaayo makakita.","Mora og natabonan ang kamera. Wala kini makakita karon.",
   "Nakatutok paubos ang kamera. Patindoga ang telepono.","Nakatutok pataas ang kamera. Patindoga ang telepono.",
   "Miinit na ang telepono, mao nga panagsa na lang motan-aw.","Init kaayo ang telepono. Mohinay pag-ayo ang giya. Palihog hunonga una ug papahuwaya kini.","Mibugnaw na ang telepono. Balik sa naandang kapaspas.",
   "Wala pa niini nga telepono ang datos sa pag-ila.","Mora og guba ang datos sa pag-ila. Palihog i-download pag-usab."],
  es=["Guía iniciada. Mira con la cámara trasera.","Guía iniciada. Mira con las dos cámaras. Lo que tapa tu cuerpo detrás de ti no se ve.",
   "No hay permiso para usar la cámara.","Otra aplicación empezó a usar la cámara y la guía se detuvo.","La cámara no funciona. La guía se detuvo.",
   "No llegan imágenes de la cámara. Ahora mismo no se ve nada.","Volvieron las imágenes de la cámara.","Está demasiado oscuro para ver bien.","Parece que la cámara está tapada. Ahora mismo no se ve nada.",
   "La cámara apunta hacia abajo. Pon el teléfono en vertical.","La cámara apunta hacia arriba. Pon el teléfono en vertical.",
   "El teléfono se está calentando; la guía mirará menos a menudo.","El teléfono está caliente. La guía va mucho más lenta. Detenla y déjalo descansar.","El teléfono se enfrió. Vuelve la velocidad normal.",
   "Los datos de reconocimiento aún no están en este teléfono.","Los datos de reconocimiento parecen dañados. Descárgalos otra vez."]),
}
S = {
 "guide_name": ("Kapamilya Serena Guide",) * 5,
 # %1 direction, %2 nearness, %3 thing
 "guide_item": ("%1$s、%2$s、%3$s","%3$s, %2$s, %1$s","%3$s, %2$s, %1$s","%3$s, %2$s, %1$s","%3$s, %2$s, %1$s"),
 "guide_item_no_distance": ("%1$s、%2$s","%2$s, %1$s","%2$s, %1$s","%2$s, %1$s","%2$s, %1$s"),
 "guide_item_no_direction": ("%1$s、%2$s","%2$s, %1$s","%2$s, %1$s","%2$s, %1$s","%2$s, %1$s"),
 "guide_between": ("。","; ","; ","; ","; "),
 "guide_and": ("と",", ",", ",", ",", "),
 "guide_people": ("人が%1$d人","%1$d people","%1$d tao","%1$d ka tawo","%1$d personas"),
 "guide_several": ("%1$sが%2$dつ","%1$s, %2$d of them","%1$s, %2$d piraso","%1$s, %2$d kabuok","%1$s, hay %2$d"),
 "guide_lots": ("%1$sがたくさん","many: %1$s","marami: %1$s","daghan: %1$s","muchos: %1$s"),
 "guide_looks_like": ("%1$sらしいもの","what looks like: %1$s","mukhang %1$s","mora og %1$s","lo que parece: %1$s"),
 "guide_writing": ("文字、「%1$s」","writing: “%1$s”","nakasulat: “%1$s”","nakasulat nga: “%1$s”","texto: «%1$s»"),
 "guide_watch_out": ("注意、%1$s","Careful: %1$s","Ingat: %1$s","Pag-amping: %1$s","Cuidado: %1$s"),
 "guide_coming": ("近づいています、%1$s","Coming closer: %1$s","Papalapit: %1$s","Nagkaduol: %1$s","Se acerca: %1$s"),
 "guide_background": ("まわりには、%1$s","In the background: %1$s","Sa paligid: %1$s","Sa palibot: %1$s","De fondo: %1$s"),
 "guide_metres": ("%1$sメートル","%1$s metres","%1$s metro","%1$s ka metro","%1$s metros"),
 "guide_feet": ("%1$sフィート","%1$s feet","%1$s talampakan","%1$s ka piye","%1$s pies"),
 "guide_side_list": ("%1$s。%2$s。","%1$s: %2$s.","%1$s: %2$s.","%1$s: %2$s.","%1$s: %2$s."),
 "guide_side_unseen": ("%1$sは、見えていません。","%1$s: not in view.","%1$s: hindi nakikita.","%1$s: wala makita.","%1$s: no está a la vista."),
 "guide_side_nothing_found": ("%1$sでは、何も見分けられていません。見落としもあります。","%1$s: nothing recognised. Things can be missed.","%1$s: walang nakilala. Maaaring may hindi napansin.","%1$s: walay nailhan. Posible nga adunay wala mamatikdi.","%1$s: nada reconocido. Puede haber cosas sin detectar."),
 "guide_side_nothing_found_before": ("%1$sは、さっき見たときは何も見分けられませんでした。今は見えていません。","%1$s: nothing recognised when last seen. Not in view now.","%1$s: walang nakilala noong huling tiningnan. Hindi nakikita ngayon.","%1$s: walay nailhan sa katapusang pagtan-aw. Wala makita karon.","%1$s: nada reconocido la última vez. Ahora no está a la vista."),
 "guide_side_partly": ("この向きは、一部しか見えていません。","Only part of this side was seen.","Bahagi lang ng panig na ito ang nakita.","Bahin lang niini nga kilid ang nakita.","Solo se vio una parte de este lado."),
 "guide_seen_ago": ("%1$d秒前に見たものも入っています。","Some of this was seen %1$d seconds ago.","Ang ilan dito ay nakita %1$d segundo na ang nakalipas.","Ang uban niini nakita %1$d ka segundo na ang milabay.","Parte de esto se vio hace %1$d segundos."),
 "guide_more": ("ほかに%1$d件。","%1$d more.","%1$d pa.","%1$d pa ka butang.","%1$d más."),
 "guide_reading": ("文字を読みます。","Reading the writing.","Binabasa ang nakasulat.","Gibasa ang nakasulat.","Leyendo el texto."),
 "guide_reading_failed": ("文字を読めませんでした。","The writing could not be read.","Hindi nabasa ang nakasulat.","Wala mabasa ang nakasulat.","No se pudo leer el texto."),
 "guide_no_writing": ("読める文字は見つかりませんでした。","No readable writing was found.","Walang nakitang mababasang sulat.","Walay nakit-an nga mabasa nga sinulat.","No se encontró texto legible."),
 "guide_stopped": ("案内を止めました。","Guide stopped.","Huminto na ang gabay.","Mihunong na ang giya.","Guía detenida."),
 "guide_stopped_screen": ("画面が消えたか、ほかの画面に移ったので、案内を止めました。","The screen went off or another screen opened, so the guide stopped.","Namatay ang screen o may ibang screen na bumukas, kaya huminto ang gabay.","Napalong ang screen o adunay laing screen nga miabli, mao nga mihunong ang giya.","La pantalla se apagó o se abrió otra, así que la guía se detuvo."),
 "guide_not_running": ("案内は止まっています。先に、案内を始めてください。","The guide is not running. Start it first.","Hindi tumatakbo ang gabay. Simulan muna ito.","Wala moandar ang giya. Sugdi una kini.","La guía no está en marcha. Iníciala primero."),
 "guide_health": ("1秒に%1$s回見ています。物を見分けるのに%2$dミリ秒、部屋や道を見るのに%3$dミリ秒、文字を読むのに%4$dミリ秒。電池の温度は%5$s度。","Looking %1$s times a second. Objects take %2$d ms, rooms and roads %3$d ms, writing %4$d ms. Battery at %5$s degrees Celsius.","Tumitingin nang %1$s beses bawat segundo. Mga bagay %2$d ms, silid at daan %3$d ms, sulat %4$d ms. Baterya: %5$s digri Celsius.","Nagtan-aw og %1$s ka beses matag segundo. Mga butang %2$d ms, kwarto ug dalan %3$d ms, sinulat %4$d ms. Baterya: %5$s ka grado Celsius.","Mira %1$s veces por segundo. Objetos %2$d ms, habitaciones y calles %3$d ms, texto %4$d ms. Batería a %5$s grados Celsius."),
 "guide_health_rear_camera": ("後ろは、自撮り側のカメラで見ています。","Behind is seen with the selfie camera.","Nakikita ang likuran gamit ang selfie camera.","Makita ang luyo gamit ang selfie camera.","Detrás se ve con la cámara frontal."),
 "guide_health_rear_memory": ("後ろは、ぐるっと回ったときに見たものを覚えています。","Behind is remembered from when you turned round.","Ang likuran ay naaalala mula noong umikot ka.","Ang luyo nahinumdoman gikan sa imong pagtuyok.","Lo de detrás se recuerda de cuando giraste."),
 "guide_health_no_rear": ("このスマホでは、後ろは分かりません。","This phone cannot tell what is behind.","Hindi malaman ng teleponong ito ang nasa likuran.","Dili mahibaloan niini nga telepono ang naa sa luyo.","Este teléfono no puede saber qué hay detrás."),
 "guide_safety_title": ("使う前に、必ず聞いてください","Please listen before you use it","Pakinggan muna bago gamitin","Palihog paminawa una gamiton","Escucha esto antes de usarla"),
 "guide_safety_note": (
  "セレナガイドは、まわりを知るための補助です。\\n\\n・段差、階段、穴、車、自転車、柱などを、見落とすことがあります。別の物と間違えることもあります。\\n・何も言わないのは、何もないという意味ではありません。\\n・頭の高さに出ているものや、ガラスは、とくに見落とします。\\n・近い、遠いは、おおよその見当です。\\n・信号の色は言いません。\\n・歩くときは、必ず白杖か盲導犬と一緒に使ってください。進むかどうかは、自分の耳と、手や足の感じで決めてください。\\n・映像は、このスマホの中だけで調べます。保存も、送信もしません。",
  "Serena Guide only helps you know what is around.\\n\\n• It can miss kerbs, stairs, holes, cars, bicycles and poles, and it can mistake one thing for another.\\n• When it says nothing, that does not mean nothing is there.\\n• It misses things at head height and glass especially often.\\n• Near and far are rough guesses.\\n• It does not tell the colour of traffic lights.\\n• When you walk, always use it together with your white cane or guide dog. Decide with your own ears, hands and feet.\\n• Pictures are examined on this phone only. They are not saved and not sent.",
  "Tulong lang ang Serena Guide para malaman ang nasa paligid.\\n\\n• Maaari nitong hindi mapansin ang gilid ng bangketa, hagdan, butas, sasakyan, bisikleta at poste, at maaari rin itong magkamali ng pagkilala.\\n• Kapag wala itong sinasabi, hindi ibig sabihin na walang naroon.\\n• Madalas nitong hindi mapansin ang mga bagay na kasintaas ng ulo at ang salamin.\\n• Tantiya lang ang malapit at malayo.\\n• Hindi nito sinasabi ang kulay ng ilaw-trapiko.\\n• Kapag naglalakad, laging gamitin ito kasama ng puting baston o gabay na aso. Magpasya gamit ang sariling pandinig at pakiramdam.\\n• Sa teleponong ito lang sinusuri ang mga larawan. Hindi ito iniimbak at hindi ipinapadala.",
  "Tabang lang ang Serena Guide aron mahibaloan ang naa sa palibot.\\n\\n• Posible nga dili niini mamatikdan ang ngilit sa agianan, hagdanan, bangag, sakyanan, bisikleta ug poste, ug posible usab nga masayop kini sa pag-ila.\\n• Kon wala kini mosulti, wala kana magpasabot nga walay anaa didto.\\n• Kanunay niining dili mamatikdan ang mga butang nga sama kataas sa ulo ug ang bildo.\\n• Banabana lang ang duol ug layo.\\n• Dili kini mosulti sa kolor sa suga sa trapiko.\\n• Kon maglakaw, gamita kini kanunay uban sa puti nga sungkod o iro nga giya. Paghukom gamit ang kaugalingong pandungog ug pagbati.\\n• Niini lang nga telepono susihon ang mga hulagway. Dili kini tipigan ug dili ipadala.",
  "Serena Guide solo ayuda a saber qué hay alrededor.\\n\\n• Puede pasar por alto bordillos, escaleras, agujeros, coches, bicicletas y postes, y puede confundir una cosa con otra.\\n• Que no diga nada no significa que no haya nada.\\n• Se le escapan sobre todo las cosas a la altura de la cabeza y el cristal.\\n• Cerca y lejos son estimaciones aproximadas.\\n• No dice el color de los semáforos.\\n• Al caminar, úsala siempre junto con tu bastón blanco o tu perro guía. Decide con tus oídos, tus manos y tus pies.\\n• Las imágenes se analizan solo en este teléfono. No se guardan ni se envían."),
 "guide_safety_accept": ("聞きました。使います","I have listened. Use it","Napakinggan ko na. Gamitin","Napaminawan na nako. Gamiton","Lo he escuchado. Usarla"),
 "guide_download_title": ("見分けるためのデータ","Recognition data","Data sa pagkilala","Datos sa pag-ila","Datos de reconocimiento"),
 "guide_download_ask": ("物や文字を見分けるためのデータを、最初に一度だけダウンロードします。大きさは約%1$dメガバイトです。始めますか？","The data for recognising things and writing is downloaded once. It is about %1$d megabytes. Start?","Minsan lang ida-download ang data sa pagkilala ng mga bagay at sulat. Mga %1$d megabyte ito. Simulan?","Kausa ra i-download ang datos sa pag-ila sa mga butang ug sinulat. Mga %1$d ka megabyte kini. Sugdan?","Los datos para reconocer cosas y texto se descargan una sola vez. Ocupan unos %1$d megabytes. ¿Empezar?"),
 "guide_download_metered": ("今はモバイル通信か、通信量に限りのある接続です。Wi-Fiでのダウンロードをおすすめします。","You are on mobile data or a limited connection. Wi-Fi is recommended.","Naka-mobile data o limitadong koneksyon ka ngayon. Mas mainam ang Wi-Fi.","Naka-mobile data o limitado nga koneksyon ka karon. Mas maayo ang Wi-Fi.","Estás con datos móviles o una conexión limitada. Se recomienda Wi-Fi."),
 "guide_download_start": ("ダウンロードする","Download","I-download","I-download na","Descargar"),
 "guide_download_later": ("あとで","Later","Mamaya na","Unya na","Más tarde"),
 "guide_download_progress": ("ダウンロード中、%1$dパーセント","Downloading, %1$d percent","Nagda-download, %1$d porsiyento","Nag-download, %1$d ka porsiyento","Descargando, %1$d por ciento"),
 "guide_download_done": ("ダウンロードが終わりました。","Download finished.","Tapos na ang pag-download.","Nahuman na ang pag-download.","Descarga terminada."),
 "guide_download_failed": ("ダウンロードできませんでした。通信を確かめて、もう一度ためしてください。","The download failed. Check the connection and try again.","Hindi na-download. Tingnan ang koneksyon at subukan muli.","Wala ma-download. Susiha ang koneksyon ug sulayi pag-usab.","No se pudo descargar. Revisa la conexión e inténtalo de nuevo."),
 "guide_download_no_space": ("スマホの空きが足りません。約%1$dメガバイト空けてください。","Not enough free space. Please free about %1$d megabytes.","Kulang ang libreng espasyo. Magbakante ng mga %1$d megabyte.","Kulang ang libre nga espasyo. Paghawan og mga %1$d ka megabyte.","No hay espacio suficiente. Libera unos %1$d megabytes."),
 "guide_panel_started": ("指先読みを始めました。パネル全体が映るように、スマホを向けてください。","Finger reading started. Point the phone so that the whole panel is in view.","Nagsimula na ang pagbasa sa dulo ng daliri. Itutok ang telepono para makita ang buong panel.","Nagsugod na ang pagbasa sa tumoy sa tudlo. Itutok ang telepono aron makita ang tibuok panel.","Lectura con el dedo iniciada. Apunta el teléfono para que se vea todo el panel."),
 "guide_panel_stopped": ("指先読みを止めました。","Finger reading stopped.","Huminto na ang pagbasa sa dulo ng daliri.","Mihunong na ang pagbasa sa tumoy sa tudlo.","Lectura con el dedo detenida."),
 "guide_panel_learned": ("文字を%1$d個覚えました。指をパネルに置いてください。","%1$d labels learned. Put your finger on the panel.","%1$d sulat ang natandaan. Ilagay ang daliri sa panel.","%1$d ka sinulat ang nahinumdoman. Ibutang ang tudlo sa panel.","%1$d textos memorizados. Pon el dedo en el panel."),
 "guide_panel_maybe": ("たぶん、%1$s","Maybe: %1$s","Marahil: %1$s","Tingali: %1$s","Quizá: %1$s"),
 "guide_panel_between": ("%1$sと%2$sの間","Between %1$s and %2$s","Sa pagitan ng %1$s at %2$s","Taliwala sa %1$s ug %2$s","Entre %1$s y %2$s"),
 "guide_panel_no_writing": ("近くに読める文字がありません。","No readable writing near the finger.","Walang mababasang sulat malapit sa daliri.","Walay mabasa nga sinulat duol sa tudlo.","No hay texto legible cerca del dedo."),
 "guide_panel_lost": ("パネルが見えません。手を少しどけて、パネルを映してください。","The panel is hidden. Move your hand aside a little and show the panel.","Natatakpan ang panel. Itabi nang kaunti ang kamay at ipakita ang panel.","Natabonan ang panel. Ipadaplin og gamay ang kamot ug ipakita ang panel.","El panel no se ve. Aparta un poco la mano y muestra el panel."),
 "guide_panel_labels": ("覚えた文字は、%1$s","Labels: %1$s","Mga sulat: %1$s","Mga sinulat: %1$s","Textos: %1$s"),
 "guide_panel_nothing_yet": ("まだ、文字を覚えていません。","No labels learned yet.","Wala pang natandaang sulat.","Wala pay nahinumdoman nga sinulat.","Todavía no hay textos memorizados."),
 "guide_panel_note": (
  "指先読みは、パネルに書いてある文字と、指の位置を、カメラで見て当てています。違う名前を言うことがあります。\\n\\n・火や熱を使う機械、薬に関わる機械、工具や大きな機械では、これだけを頼りに押さないでください。\\n・触るだけで動くパネルもあります。指を置くと動くものは、先に電源やロックを確かめてください。\\n・「たぶん」と言ったときは、確かではありません。",
  "Finger reading looks at the writing on the panel and at your finger, and works out what is under it. It can say the wrong name.\\n\\n• Do not rely on it alone for anything with fire or heat, for medical devices, or for tools and large machines.\\n• Some panels react to a light touch. If touching starts something, check the power or the lock first.\\n• When it says maybe, it is not certain.",
  "Tinitingnan ng pagbasa sa dulo ng daliri ang sulat sa panel at ang iyong daliri para malaman kung ano ang nasa ilalim nito. Maaari itong magkamali ng pangalan.\\n\\n• Huwag umasa rito lamang para sa anumang may apoy o init, mga gamit na medikal, at mga makina.\\n• May mga panel na gumagana sa bahagyang hipo. Tingnan muna ang kuryente o ang lock.\\n• Kapag sinabi nitong marahil, hindi ito tiyak.",
  "Tan-awon sa pagbasa sa tumoy sa tudlo ang sinulat sa panel ug ang imong tudlo aron mahibaloan kon unsay naa sa ilalom niini. Posible nga masayop kini sa ngalan.\\n\\n• Ayaw pagsalig niini lang alang sa bisan unsang adunay kalayo o kainit, sa mga galamiton nga medikal, ug sa mga makina.\\n• Adunay mga panel nga moandar sa gaan nga hikap. Susiha una ang kuryente o ang lock.\\n• Kon moingon kini og tingali, dili kini sigurado.",
  "La lectura con el dedo mira el texto del panel y tu dedo, y deduce qué hay debajo. Puede decir un nombre equivocado.\\n\\n• No te fíes solo de ella para nada con fuego o calor, aparatos médicos, herramientas o máquinas grandes.\\n• Algunos paneles reaccionan a un toque leve. Comprueba antes la corriente o el bloqueo.\\n• Cuando dice quizá, no hay certeza."),
 "guide_permission_why": ("まわりの物を見分けるために、カメラを使います。映像はこのスマホの中だけで調べ、保存も送信もしません。次に出る画面で、許可を選んでください。","The camera is used to recognise what is around you. Pictures are examined on this phone only, never saved or sent. Please choose Allow on the next screen.","Gagamitin ang kamera para makilala ang nasa paligid. Sa teleponong ito lang sinusuri ang mga larawan, hindi iniimbak o ipinapadala. Piliin ang payagan sa susunod na screen.","Gamiton ang kamera aron mailhan ang naa sa palibot. Niini lang nga telepono susihon ang mga hulagway, dili tipigan o ipadala. Pilia ang tugoti sa sunod nga screen.","La cámara se usa para reconocer lo que hay a tu alrededor. Las imágenes se analizan solo en este teléfono; no se guardan ni se envían. Elige Permitir en la siguiente pantalla."),
}
# The screen of the Guide app itself.
APP = {
 "app_name": ("Kapamilya Serena Guide",) * 5,
 "start": ("案内を始める","Start the guide","Simulan ang gabay","Sugdi ang giya","Iniciar la guía"),
 "stop": ("案内を止める","Stop the guide","Itigil ang gabay","Hunonga ang giya","Detener la guía"),
 "ask_heading": ("今のまわりを聞く","Ask what is around now","Itanong kung ano ang nasa paligid","Pangutan-a kon unsay naa sa palibot","Preguntar qué hay alrededor"),
 "all_sides": ("前、右、後ろ、左をまとめて聞く","All sides: ahead, right, behind, left","Lahat ng panig: harap, kanan, likod, kaliwa","Tanang kilid: atubangan, tuo, luyo, wala","Todos los lados: delante, derecha, detrás, izquierda"),
 "side_front": ("前を聞く","Ahead","Harap","Atubangan","Delante"),
 "side_right": ("右を聞く","Right","Kanan","Tuo","Derecha"),
 "side_behind": ("後ろを聞く","Behind","Likod","Luyo","Detrás"),
 "side_left": ("左を聞く","Left","Kaliwa","Wala","Izquierda"),
 "read_writing": ("カメラに映っている文字を読む","Read the writing in view","Basahin ang sulat na nakikita ng kamera","Basaha ang sinulat nga makita sa kamera","Leer el texto que ve la cámara"),
 "repeat": ("もう一度聞く","Say it again","Ulitin","Usba pagsulti","Repetir"),
 "panel_heading": ("つるつるのパネルを指で読む","Read a flat panel with your finger","Basahin ang patag na panel gamit ang daliri","Basaha ang hapsay nga panel gamit ang tudlo","Leer un panel liso con el dedo"),
 "panel_start": ("指先読みを始める","Start finger reading","Simulan ang pagbasa sa dulo ng daliri","Sugdi ang pagbasa sa tumoy sa tudlo","Iniciar lectura con el dedo"),
 "panel_stop": ("指先読みを止める","Stop finger reading","Itigil ang pagbasa sa dulo ng daliri","Hunonga ang pagbasa sa tumoy sa tudlo","Detener lectura con el dedo"),
 "panel_labels": ("覚えた文字を全部聞く","Hear all labels","Pakinggan ang lahat ng sulat","Paminawa ang tanang sinulat","Oír todos los textos"),
 "level_heading": ("どれだけ読むか","How much to read","Gaano karami ang babasahin","Unsa kadaghan ang basahon","Cuánto leer"),
 "settings_heading": ("設定","Settings","Mga setting","Mga setting","Ajustes"),
 "set_front_camera": ("自撮り側のカメラも使って、後ろも見る","Use the selfie camera too, to see behind","Gamitin din ang selfie camera para makita ang likuran","Gamita usab ang selfie camera aron makita ang luyo","Usar también la cámara frontal para ver detrás"),
 "set_ticking": ("静かなときも、動いている合図の音を鳴らす","Soft beep while there is nothing to say","Mahinang tunog kapag walang sinasabi","Hinay nga tingog kon walay isulti","Pitido suave cuando no hay nada que decir"),
 "set_vibrate": ("近いものがあるときに振動する","Vibrate when something is close","Mag-vibrate kapag may malapit","Mag-vibrate kon adunay duol","Vibrar cuando hay algo cerca"),
 "set_feet": ("距離をフィートで言う","Say distances in feet","Sabihin ang layo sa talampakan","Isulti ang gilay-on sa piye","Decir las distancias en pies"),
 "more_heading": ("その他","More","Iba pa","Uban pa","Más"),
 "note_again": ("使う前の注意を、もう一度読む","Read the safety note again","Basahin muli ang paalala sa kaligtasan","Basaha pag-usab ang pahinumdom sa kaluwasan","Leer otra vez el aviso de seguridad"),
 "health": ("動きぐあいを聞く","How is it running","Kumusta ang takbo nito","Kumusta ang dagan niini","Cómo está funcionando"),
 "delete_data": ("見分けるためのデータを消す","Delete the recognition data","Burahin ang data sa pagkilala","Papasa ang datos sa pag-ila","Borrar los datos de reconocimiento"),
 "delete_done": ("データを消しました。次に始めるときに、もう一度ダウンロードします。","The data was deleted. It will be downloaded again next time.","Nabura na ang data. Ida-download muli sa susunod.","Napapas na ang datos. I-download pag-usab sa sunod.","Datos borrados. Se descargarán de nuevo la próxima vez."),
 "last_said_heading": ("最後に言ったこと","Last thing said","Huling sinabi","Kataposang gisulti","Lo último que dijo"),
 "nothing_said": ("まだ何も言っていません。","Nothing said yet.","Wala pang sinasabi.","Wala pay gisulti.","Todavía no ha dicho nada."),
 "ok": ("分かりました","OK","OK","OK","Aceptar"),
 "cancel": ("やめる","Cancel","Kanselahin","Kanselahon","Cancelar"),
 "permission_settings": ("カメラの許可がないので始められません。スマホの設定で、このアプリのカメラを許可してください。","It cannot start without the camera permission. Allow the camera for this app in the phone settings.","Hindi makapagsimula nang walang pahintulot sa kamera. Payagan ang kamera para sa app na ito sa settings ng telepono.","Dili kini makasugod kon walay pagtugot sa kamera. Tugoti ang kamera alang niini nga app sa settings sa telepono.","No puede empezar sin permiso de cámara. Permite la cámara para esta aplicación en los ajustes del teléfono."),
 "about": ("物の見分け: D-FINE（Apache 2.0）をOpen ImagesとCOCOの写真で鍛えたもの。部屋と道: EoMT（MIT）。文字: PP-OCRv6（Apache 2.0）。手: MediaPipe（Apache 2.0）。動かす部品: ONNX Runtime（MIT）。","Objects: D-FINE (Apache 2.0), trained further on Open Images and COCO pictures. Rooms and roads: EoMT (MIT). Writing: PP-OCRv6 (Apache 2.0). Hand: MediaPipe (Apache 2.0). Runtime: ONNX Runtime (MIT).","Mga bagay: D-FINE (Apache 2.0), sinanay pa sa mga larawan ng Open Images at COCO. Silid at daan: EoMT (MIT). Sulat: PP-OCRv6 (Apache 2.0). Kamay: MediaPipe (Apache 2.0). Nagpapatakbo: ONNX Runtime (MIT).","Mga butang: D-FINE (Apache 2.0), gibansay pa sa mga hulagway sa Open Images ug COCO. Kwarto ug dalan: EoMT (MIT). Sinulat: PP-OCRv6 (Apache 2.0). Kamot: MediaPipe (Apache 2.0). Nagpadagan: ONNX Runtime (MIT).","Objetos: D-FINE (Apache 2.0), entrenado además con imágenes de Open Images y COCO. Habitaciones y calles: EoMT (MIT). Texto: PP-OCRv6 (Apache 2.0). Mano: MediaPipe (Apache 2.0). Motor: ONNX Runtime (MIT)."),
}
def q(s): return escape(s).replace("'", "\\'").replace('"', '\\"')
root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "guide-core", "src", "main", "res")
things = [l.split("|") for l in THINGS.strip().splitlines()]
for k, lang in enumerate(LANGS):
    out = ['<?xml version="1.0" encoding="utf-8"?>', "<!-- Written by tools/serena-guide/make_strings.py; change the table there. -->", "<resources>"]
    for n, v in S.items():
        assert len(v) == 5, n
        out.append(f'    <string name="{n}">{q(v[k])}</string>')
    for t in things:
        assert len(t) == 6, t
        out.append(f'    <string name="guide_thing_{t[0].lower()}">{q(t[k + 1])}</string>')
    for n, d in ARRAYS.items():
        assert len({len(d[x]) for x in LANGS}) == 1, n
        out.append(f'    <string-array name="{n}">'); out += [f"        <item>{q(i)}</item>" for i in d[lang]]; out.append("    </string-array>")
    out.append("</resources>\n")
    for folder in {"en": ["values", "values-en"], "ceb": ["values-b+ceb"]}.get(lang, ["values-" + lang]):
        os.makedirs(os.path.join(root, folder), exist_ok=True)
        open(os.path.join(root, folder, "strings.xml"), "w", encoding="utf-8").write("\n".join(out))
    for folder in {"en": ["values", "values-en"], "ceb": ["values-b+ceb"]}.get(lang, ["values-" + lang]):
        d = os.path.join(root, "..", "..", "..", "..", "guide", "src", "main", "res", folder)
        os.makedirs(d, exist_ok=True)
        rows = "\n".join(f'    <string name="{n}">{q(v[k])}</string>' for n, v in APP.items())
        open(os.path.join(d, "strings.xml"), "w", encoding="utf-8").write('<?xml version="1.0" encoding="utf-8"?>\n<!-- Written by tools/serena-guide/make_strings.py; change the table there. -->\n<resources>\n' + rows + "\n</resources>\n")
print("ok", len(S), len(things), len(APP))
