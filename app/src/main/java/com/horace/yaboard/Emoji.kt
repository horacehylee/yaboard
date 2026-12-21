package com.horace.yaboard

data class EmojiEntry(val emoji: String, val keywords: String)

// Category label plus "glyph keywords|glyph keywords" rows, split on load.
object Emoji {
    val categories: List<Pair<String, List<EmojiEntry>>> = parse(
        "Smileys" to (
            "😀 grin happy smile|😁 grin beaming smile|😂 laugh lol joy tears|🤣 rofl laugh floor|" +
            "😊 blush shy smile sweet|😍 love adore heart eyes|🤩 starstruck stars amazed excited|" +
            "😘 kiss love lips|😉 wink flirty|😋 yum delicious tongue tasty|🤪 silly crazy zany goofy|" +
            "🤔 thinking hmm wonder|🙄 eyeroll annoyed rolling|😐 neutral meh blank|😴 sleep tired zzz nap|" +
            "😢 cry sad tear upset|😭 sob cry weep bawling|😤 steam angry triumph huff|😡 angry rage mad furious|" +
            "🤯 mindblown explode shock stunned|🥳 party celebrate cheers|😬 grimace awkward yikes|" +
            "😱 scream shock fear scared|🥰 love hearts adored smile|😏 smirk sly smug|🤗 hug thanks|" +
            "🤫 shush quiet secret|🥶 cold freezing ice|🥵 hot heat sweating|😵 dizzy dead knockout"
            ),
        "Gestures" to (
            "👍 thumbsup like yes good approve|👎 thumbsdown dislike no bad|👏 clap applause bravo|" +
            "🙌 hooray praise celebrate yay|👋 wave hello hi bye|🤝 handshake deal agree|" +
            "🙏 pray thanks please beg|💪 muscle strong flex arm|🤞 luck crossed fingers hope|" +
            "✌️ peace victory two|👌 ok perfect fine|✋ stop raise highfive hand|" +
            "🤙 shaka call hangloose|👀 eyes look watch peek|🧠 brain smart mind|👶 baby kid|" +
            "🎓 graduate student school|👑 crown king queen|💀 skull death dead|👻 ghost boo halloween|" +
            "🤖 robot bot ai|🎃 halloween pumpkin spooky|🤡 clown joke|😈 devil evil mischievous|" +
            "👼 angel innocent"
            ),
        "Animals" to (
            "🐶 dog puppy pet|🐱 cat kitten pet|🐭 mouse mice|🐹 hamster pet|🐰 rabbit bunny hare|" +
            "🦊 fox|🐻 bear|🐼 panda|🐨 koala|🐯 tiger|🦁 lion|🐮 cow moo|🐷 pig hog|" +
            "🐸 frog toad|🐵 monkey ape|🐔 chicken hen rooster|🐧 penguin|🐦 bird tweet|" +
            "🦆 duck quack|🦉 owl night|🐴 horse pony|🦄 unicorn magic|🐝 bee buzz honey|" +
            "🦋 butterfly|🐢 turtle slow|🐍 snake serpent|🐙 octopus|🐬 dolphin|🐳 whale|" +
            "🦈 shark|🦀 crab|🐠 fish tropical reef"
            ),
        "Food" to (
            "🍎 apple fruit red|🍌 banana|🍇 grapes fruit|🍉 watermelon summer|🍓 strawberry berry|" +
            "🍒 cherry fruit|🍑 peach butt|🥭 mango tropical|🍍 pineapple tropical|🥝 kiwi fruit|" +
            "🥑 avocado toast|🍅 tomato|🌽 corn|🥕 carrot vegetable|🍞 bread toast|🧀 cheese|" +
            "🍳 egg fried breakfast|🥞 pancakes breakfast|🥓 bacon breakfast|🍔 burger hamburger fastfood|" +
            "🍟 fries chips fastfood|🍕 pizza slice|🌭 hotdog|🌮 taco mexican|🌯 burrito wrap|" +
            "🥗 salad healthy|🍜 noodles ramen soup|🍣 sushi japanese|🍚 rice bowl|" +
            "🍦 icecream cone dessert|🍩 donut doughnut sweet|🍪 cookie biscuit sweet|" +
            "🎂 cake birthday celebrate|🍰 cake dessert slice|🍫 chocolate sweet|🍬 candy sweet|" +
            "☕ coffee tea cafe morning|🍵 tea green matcha|🧋 bubbletea boba milk|" +
            "🍺 beer drunk pub|🍻 beers cheers pub|🍷 wine glass red|🍸 cocktail martini bar|" +
            "🥤 soda cup straw drink|🥛 milk glass"
            ),
        "Activity" to (
            "⚽ soccer football sport|🏀 basketball sport|🏈 football american sport|" +
            "⚾ baseball sport|🎾 tennis sport|🏐 volleyball sport|🏓 pingpong tabletennis sport|" +
            "🏸 badminton sport|🥊 boxing punch sport|🎯 target dart bullseye aim|" +
            "🎮 videogame controller gaming play|🎲 dice game random|🎨 art paint palette draw|" +
            "🎬 movie film clapper cinema|🎤 microphone sing karaoke voice|🎧 headphones music audio|" +
            "🎸 guitar rock music|🎹 piano music keys|🥁 drum beat music|🎺 trumpet horn music|" +
            "🎻 violin music classical|🏃 run running sport|🚴 cycling bike sport|" +
            "🏊 swim swimming sport|🧘 yoga meditate calm|🏆 trophy win champion prize|" +
            "🥇 gold medal first win"
            ),
        "Travel" to (
            "🚗 car drive|🚕 taxi cab uber|🚌 bus|🏎️ racecar fast sport|🚓 police car|" +
            "🚑 ambulance hospital|🚒 firetruck|🚚 truck delivery|🚜 tractor farm|" +
            "🛵 scooter moped|🚲 bicycle bike cycle|✈️ airplane flight travel plane|" +
            "🚀 rocket launch space|🚁 helicopter|⛵ sailboat sailing sea|🚤 speedboat sea|" +
            "🚂 train locomotive|🚇 subway metro underground|🧭 compass navigate direction|" +
            "🏝️ island beach vacation desert|🏔️ mountain snow climb|🌋 volcano lava|" +
            "🗽 newyork liberty usa|🗼 tokyo japan tower|🏰 castle fairytale|🎡 ferriswheel fair|" +
            "🎢 rollercoaster theme park|🏨 hotel stay|🏠 home house|🏢 office building work|" +
            "🌅 sunrise dawn morning|🌇 sunset dusk evening|🌃 night city lights"
            ),
        "Objects" to (
            "💡 bulb light idea|🔋 battery power charge|🔌 plug electric outlet|" +
            "💻 laptop computer work|📱 mobile phone call|📷 camera photo picture|" +
            "🎥 camera video film|🔍 search magnifier find zoom|🔒 lock secure locked|" +
            "🔓 unlock open|🔑 key unlock password|🔧 wrench fix tool|🔨 hammer build tool|" +
            "🧲 magnet attract|🔬 microscope science lab|🔭 telescope stars space|" +
            "💊 pill medicine drug|💉 vaccine shot injection health|🚿 shower bath wash|" +
            "🧼 soap wash clean|🧹 broom sweep clean|🛒 shopping cart buy store|" +
            "🎁 gift present birthday|🎈 balloon party birthday|🎉 partypopper celebrate confetti tada yay|" +
            "🎊 confetti party celebrate|🎀 ribbon bow gift|📔 notebook journal write|" +
            "📚 books read study library|📖 book open read|📰 newspaper news|" +
            "📧 email mail message|📦 package box parcel delivery|📌 pin pushpin mark|" +
            "📎 clip paperclip attach|✂️ scissors cut|⏰ alarm clock wake time|" +
            "⌚ watch time wrist|📅 calendar date schedule|🕐 clock time hour"
            ),
        "Symbols" to (
            "❤️ heart red love like|🧡 heart orange|💛 heart yellow|💚 heart green|" +
            "💙 heart blue|💜 heart purple|🖤 heart black dark|💔 heartbreak broken love sad|" +
            "💯 hundred perfect score keepgoing|✨ sparkles shine magic clean new|" +
            "⭐ star favorite|🌟 glow star shine|💫 dizzy star sparkle|⚡ zap lightning power fast thunder|" +
            "🔥 fire lit hot flame burning|💥 boom explosion collision burst|" +
            "💬 speech bubble comment chat say|💭 thought think dream|💤 zzz sleep snore tired|" +
            "✅ check done yes complete|❌ cross no wrong cancel|⚠️ warning caution alert|" +
            "❓ question unknown ask|❗ exclamation important|🔴 red dot record|" +
            "🟢 green dot online|🔵 blue dot"
            ),
    )

    private fun parse(vararg pairs: Pair<String, String>): List<Pair<String, List<EmojiEntry>>> =
        pairs.map { (label, body) ->
            label to body.split("|").mapNotNull { part ->
                part.trim().split(" ", limit = 2).takeIf { it.size == 2 }?.let { (glyph, kw) -> EmojiEntry(glyph, kw.lowercase()) }
            }
        }
}
