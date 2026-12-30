import {cpSync, mkdirSync, readFileSync, writeFileSync, rmSync} from 'node:fs'
import {fileURLToPath} from 'node:url'
import {join, dirname} from 'node:path'
import {marked} from 'marked'
import {locales} from './locales.mjs'

const repo = 'https://github.com/evening0twilight/zzz'
const base = 'https://evening0twilight.github.io/zzz/'
const root = fileURLToPath(new URL('../', import.meta.url))
const out = join(root, 'dist/pages')
const read = path => readFileSync(join(root, path), 'utf8')
function write(path, content) {
  mkdirSync(dirname(join(out, path)), {recursive:true})
  writeFileSync(join(out, path), content)
}
const version = read('app/build.gradle.kts').match(/versionName = "([\d.]+)"/)[1]
const release = repo + '/releases/tag/v' + version
const download = repo + '/releases/download/v' + version + '/'
const apk = download + 'zzz-auction-android-arm64.apk'
const escape = value => value.replaceAll('&','&amp;').replaceAll('"','&quot;').replaceAll('<','&lt;')
const abs = path => new URL(path, base).href
const alternate = [...locales, {lang:'x-default', path:''}]
const paths = [...locales.map(l => l.path), 'web/']

function meta(page, tool = false) {
  const {title,description,region,lang,path,name} = page
  const url = abs(path)
  const image = abs('share.png')
  const app = tool ? {
    '@type':'WebApplication', operatingSystem:'Web', softwareVersion:'2.0', inLanguage:'zh-Hans'
  } : {
    '@type':'MobileApplication', operatingSystem:'Android 8.0+', softwareVersion:version,
    downloadUrl:apk, inLanguage:'zh-Hans', softwareRequirements:'ARM64'
  }
  const data = {
    '@context':'https://schema.org', '@type':'WebPage', url, name:title, description,
    inLanguage:lang, mainEntity:{...app, name, url, description, image, applicationCategory:'UtilitiesApplication',
      offers:{'@type':'Offer', price:'0', priceCurrency:'USD'}}
  }
  return `<link rel="canonical" href="${url}">
${tool ? '' : alternate.map(l=>`<link rel="alternate" hreflang="${l.lang}" href="${abs(l.path)}">`).join('\n')}
<meta name="robots" content="index,follow,max-image-preview:large">
<meta property="og:type" content="website">
<meta property="og:locale" content="${region}">
<meta property="og:title" content="${escape(title)}">
<meta property="og:description" content="${escape(description)}">
<meta property="og:url" content="${url}">
<meta property="og:image" content="${image}">
<meta property="og:image:width" content="1200">
<meta property="og:image:height" content="630">
<meta property="og:image:alt" content="ZZZ Auction Helper">
<meta name="twitter:card" content="summary_large_image">
<meta name="twitter:title" content="${escape(title)}">
<meta name="twitter:description" content="${escape(description)}">
<meta name="twitter:image" content="${image}">
<script type="application/ld+json">${JSON.stringify(data).replaceAll('<','\\u003c')}</script>`
}

const icons = {
  globe:'<circle cx="12" cy="12" r="9"/><ellipse cx="12" cy="12" rx="4" ry="9"/><path d="M3 12h18"/>',
  download:'<path d="M12 3v12m-5-5 5 5 5-5M4 16v4h16v-4"/>',
  arrow:'<path d="M5 19 19 5M6 5h13v13"/>',
  down:'<path d="m6 9 6 6 6-6"/>'
}
const icon = id => `<svg aria-hidden="true" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">${icons[id]}</svg>`

function guide(l) {
  const prefix = l.path ? '../' : './'
  const markdown = read(l.file)
  if (!markdown.includes(apk)) throw new Error('Check release link in ' + l.file)
  const intro = markdown.split('\n\n').find(p=>p.includes('**') && !p.startsWith('**') && !p.startsWith('['))
  const note = markdown.match(/^> (.+)$/m)[1]
  const sections = markdown.split(/^## /m).slice(1).map((part,index)=>{
    const [heading,...rest] = part.trim().split('\n')
    const id = ['start','advice','help','privacy','resources'][index]
    if (!id) throw new Error('Update section names for ' + l.file)
    const body = rest.join('\n').replace(/\]\((?:docs\/)?(BUILD|WEB.zh-CN)\.md\)/g, ']('+repo+'/blob/main/docs/$1.md)')
    return {id, heading, html:marked.parse(body)}
  })
  if (sections.length !== 5 || !intro) throw new Error('Missing guide content in ' + l.file)
  const cover = prefix+'web/'
  const menu = locales.map(lang=>`<a lang="${lang.lang}" hreflang="${lang.lang}" href="${prefix+lang.path}"${lang===l?' aria-current="page"':''}>${lang.label}</a>`).join('')
  return `<!doctype html>
<html lang="${l.lang}">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>${escape(l.title)}</title>
<meta name="description" content="${escape(l.description)}">
${meta(l)}
<link rel="icon" href="${cover}mark.svg">
<link rel="stylesheet" href="${prefix}guide.css">
</head>
<body>
<header><div class="wrap top">
<a class="brand" href="${prefix+l.path}"><img src="${cover}mark.svg" width="34" height="34" alt="">ZZZ <span>AUCTION</span></a>
<div class="tools"><details><summary>${icon('globe')}${l.label}${icon('down')}</summary><nav>${menu}</nav></details>
<a href="${repo}">GitHub ${icon('arrow')}</a></div>
</div></header>
<main>
<div class="hero"><div class="wrap hero-inner">
<div class="copy">
<div class="os">ANDROID 8.0+　/　ARM64　<span>V${version} BETA</span></div>
<h1><span>${l.game}</span> ${l.name}</h1>
<p>${marked.parseInline(intro)}</p>
<div class="buttons"><a href="${apk}">${icon('download')}${l.download}</a><a href="${cover}">${l.web}${icon('arrow')}</a></div>
<div class="links"><a href="${release}">${l.notes}</a>　·　<a href="${download}SHA256SUMS">SHA-256</a></div>
</div>
<div class="illustration" aria-hidden="true">
<img src="${cover}crate.svg" width="520" height="283" alt="">
<div class="ticket">
<div class="serial">${l.sample}　/　R2 <b>SCAN　02</b></div>
<div class="value"><div>${l.ceiling}<strong>2,000,000</strong></div><div>${l.rate}<strong>88.5%</strong></div></div>
</div></div>
</div></div>
<div class="wrap layout">
<aside><strong>${l.contents}</strong><nav>${sections.map((s,i)=>`<a href="#${s.id}"><span>0${i+1}</span>${escape(s.heading)}</a>`).join('')}</nav></aside>
<article>
<div class="note">${marked.parseInline(note)}</div>
${sections.map(s=>`<section id="${s.id}"><h2>${escape(s.heading)}</h2>\n${s.html}</section>`).join('\n')}
</article></div>
</main>
<footer class="wrap"><a href="${repo}">ZZZ Auction Helper · GitHub</a><a href="${prefix}sitemap.xml">Sitemap</a></footer>
</body></html>\n`
}

// Only the generated site and the public browser app belong in the Pages artifact.
rmSync(out,{recursive:true,force:true})
cpSync(join(root,'web'),join(out,'web'),{recursive:true})
for (const file of ['share.png','guide.css']) cpSync(join(root,'site',file),join(out,file))
for (const l of locales) write(l.path+'index.html', guide(l))
const web = read('web/index.html')
const tool = {...locales[0], path:'web/', name:'绝区零拍卖大亨在线估价计算器',
  title:web.match(/<title>([^<]+)<\/title>/)[1],
  description:web.match(/<meta name="description" content="([^"]+)"/)[1]}
write('web/index.html',web.replace('</head>',meta(tool,true)+'\n</head>')
  .replace('<footer class="wrap">','<footer class="wrap"><a href="../" style="color:var(--green)">安卓助手下载与使用指南</a>'))
write('sitemap.xml',`<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
${paths.map(path=>`  <url><loc>${abs(path)}</loc></url>`).join('\n')}
</urlset>\n`)
write('robots.txt',`User-agent: *\nAllow: /\nSitemap: ${abs('sitemap.xml')}\n`)
