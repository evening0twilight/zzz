// Runs after the generator, before publishing. No browser or network needed.
import assert from 'node:assert/strict'
import {readFileSync, existsSync} from 'node:fs'
import {locales} from './locales.mjs'

const out = new URL('../dist/pages/', import.meta.url)
const host = 'https://evening0twilight.github.io/zzz/'
const read = name => readFileSync(new URL(name, out), 'utf8')
const pages = [...locales, {path:'web/'}]
const sitemap = [...read('sitemap.xml').matchAll(/<loc>(.*?)<\/loc>/g)].map(m=>m[1])
assert.deepEqual(sitemap,pages.map(l=>host+l.path))
assert.ok(read('robots.txt').includes('Sitemap: '+host+'sitemap.xml'))
const image = readFileSync(new URL('share.png',out))
assert.equal(image.readUInt32BE(16),1200)
assert.equal(image.readUInt32BE(20),630)
const titles = new Set(), descriptions = new Set()
for (const l of pages) {
  const page = read(l.path+'index.html')
  const url = host+l.path
  const json = JSON.parse(page.match(/<script type="application\/ld\+json">(.+?)<\/script>/)[1])
  assert.equal(json.url,url)
  assert.equal(json.mainEntity.image,host+'share.png')
  assert.ok(page.includes('<link rel="canonical" href="'+url+'">'))
  assert.ok(page.includes('property="og:url" content="'+url+'"'))
  assert.ok(page.includes('name="twitter:card" content="summary_large_image"'))
  assert.equal((page.match(/<h1(?: |>)/g)||[]).length,1)
  titles.add(page.match(/<title>(.+)<\/title>/)[1])
  descriptions.add(page.match(/<meta name="description" content="([^"]+)"/)[1])
  for(const [,href] of page.matchAll(/(?:href|src)="([^"]+)"/g)){
    if (href.startsWith('#')) {
      assert.ok(page.includes('id="'+href.slice(1)+'"'),href)
      continue
    }
    const target = new URL(href, url).href
    if (target.startsWith(host)){
      const relative = target.slice(host.length)+(target.endsWith('/')?'index.html':'')
      assert.ok(existsSync(new URL(relative,out)),url+' -> '+target)
    } else assert.ok(href.startsWith('https://'),href)
  }
  if (l.lang) {
    assert.equal(json.inLanguage,l.lang)
    assert.ok(page.includes('href="'+json.mainEntity.downloadUrl+'"'))
    assert.ok(page.includes('hreflang="x-default" href="'+host+'"'))
    for(const alt of locales) {
      assert.ok(page.includes('rel="alternate" hreflang="'+alt.lang+'" href="'+host+alt.path+'"'))
    }
    assert.equal((page.match(/<table>/g)||[]).length,2)
  }
}
assert.equal(titles.size,pages.length)
assert.equal(descriptions.size,pages.length)
console.log('Verified '+pages.length+' pages, local links, metadata, language variants, sitemap and preview.')
