# Plays the start of the tutorial in a 1000x750 desktop viewport (stage = 1000x750, so
# known game coordinates apply 1:1). Static files come via the LocalAssets emulation.
import asyncio, sys, uuid
exec(open('/tmp/t4.py').read().split('async def main')[0])
PORT=sys.argv[1]
STEPS=[(497,592,2),(497,592,6),(590,421,4),(793,625,4),(250,431,4),(229,432,4),(229,420,5),(229,420,5),(229,420,5),(229,420,5),
       (42,535,4),(806,104,3),(229,405,5),(298,384,3),(256,387,8),(746,217,4),(45,535,4),(811,106,4),(591,422,4),(45,535,4),(811,106,4),
       (435,452,4),(500,300,3)]
async def main():
    async with async_playwright() as p:
        b=await p.chromium.launch(executable_path="/usr/bin/google-chrome",args=["--use-gl=angle","--use-angle=swiftshader","--enable-unsafe-swiftshader","--autoplay-policy=no-user-gesture-required"])
        ctx=await b.new_context(viewport={"width":1000,"height":750})
        await ctx.add_cookies([{"name":"session","value":str(uuid.uuid4()),"domain":"127.0.0.1","path":"/"}])
        pg=await ctx.new_page(); await pg.route("**/*", handler)
        await pg.goto(f"http://127.0.0.1:{PORT}/mobile"); await asyncio.sleep(150)
        for x,y,w in STEPS:
            await pg.mouse.move(x,y,steps=4); await pg.mouse.click(x,y); await asyncio.sleep(w)
        await pg.screenshot(path="/tmp/shots/rec_end.png"); await b.close()
asyncio.run(main())
