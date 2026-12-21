import re, pathlib
site = pathlib.Path(__file__).resolve().parent.parent / 'site'
p = site / 'index.html'; s = p.read_text()
for a, b in [
 ('<p class="stores-lbl">Disponible muy pronto para iOS y Android</p>', '<p class="stores-lbl">Disponible para iOS y Android</p>'),
 ('aria-label="Próximamente en el App Store"', 'aria-label="Descargar en el App Store"'),
 ('aria-label="Próximamente en Google Play"', 'aria-label="Disponible en Google Play"'),
 ('<small>Próximamente en el</small><b>App Store</b>', '<small>Descárgalo en el</small><b>App Store</b>'),
 ('<small>Próximamente en</small><b>Google Play</b>', '<small>Disponible en</small><b>Google Play</b>'),
 ('<h3 id="soon-t">Muy pronto</h3>', '<h3 id="soon-t">Descarga LISA Mx</h3>'),
 ('<p id="soon-p">LISA Mx todavía no está publicada en las tiendas. Regístrate y te avisamos el día del lanzamiento.</p>', '<p id="soon-p">Regístrate y te enviamos el enlace de descarga.</p>'),
 ('href="registro.html?ruta=apoyo">Avísenme</a>', 'href="registro.html?ruta=apoyo">Enviarme el enlace</a>')]:
    s = s.replace(a, b)
p.write_text(s)
j = site / 'js' / 'site.js'; t = j.read_text()
m = re.search(r"  \$\$\('\.store'\)\.forEach\(b => b\.addEventListener\('click', \(\) =>\n.*?'Avísenme', 'registro\.html\?ruta=apoyo'\)\)\);\n", t, re.S)
if m:
    t = t.replace(m.group(0), """  // Enlaces de las tiendas: pega aquí la URL pública de cada ficha cuando la tengas.
  // Con URL, la insignia abre la tienda; sin URL, abre el registro para enviar el enlace después.
  const STORES = {
    'App Store': '',   // p. ej. https://apps.apple.com/mx/app/lisa-mx/id0000000000
    'Google Play': '', // p. ej. https://play.google.com/store/apps/details?id=com.iscmx.lisamx
  };
  $$('.store').forEach(b => b.addEventListener('click', () => {
    const url = STORES[b.dataset.store];
    if (url) { location.href = url; return; }
    open('Descarga LISA Mx en ' + b.dataset.store,
      'Regístrate y te enviamos el enlace de descarga a tu correo.',
      'Enviarme el enlace', 'registro.html?ruta=apoyo');
  }));
""")
t = t.replace('// Diálogo "muy pronto" (tiendas y pagos simulados).', '// Diálogo de tiendas y pagos.')
j.write_text(t)
a = site / 'admin' / 'index.html'
if a.exists():
    a.write_text(a.read_text().replace('Hoy abren el aviso "muy pronto"; al publicar la app,', 'Sin enlace configurado abren el registro; con enlace (STORES en js/site.js),'))
print('Listo')
