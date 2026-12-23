import com.vast.safestride.*
fun main() {
    val q = QueryResponseAgent(SharedSceneMemory())
    var bad = 0
    fun expect(say: String, test: (QueryResponseAgent.Command) -> Boolean, what: String) {
        val c = q.parse(say); val ok = test(c); if (!ok) bad++
        println((if (ok) "PASS " else "FAIL ") + "\"$say\" -> ${c::class.simpleName}${if (c is QueryResponseAgent.Command.Remember) "(${c.name})" else if (c is QueryResponseAgent.Command.StartMapping) "(${c.name})" else if (c is QueryResponseAgent.Command.LoadMap) "(${c.name})" else ""}  expected $what")
    }
    expect("start mapping", { it is QueryResponseAgent.Command.StartMapping }, "StartMapping")
    expect("map this room", { it is QueryResponseAgent.Command.StartMapping }, "StartMapping")
    expect("start mapping this office called main office", { it is QueryResponseAgent.Command.StartMapping && it.name == "main office" }, "StartMapping(main office)")
    expect("finish mapping", { it is QueryResponseAgent.Command.FinishMapping }, "FinishMapping")
    expect("stop mapping", { it is QueryResponseAgent.Command.FinishMapping }, "FinishMapping (not plain Stop)")
    expect("save the map", { it is QueryResponseAgent.Command.FinishMapping }, "FinishMapping")
    expect("remember this place as my desk", { it is QueryResponseAgent.Command.Remember && it.name == "my desk" }, "Remember(my desk)")
    expect("save this as the printer", { it is QueryResponseAgent.Command.Remember && it.name == "the printer" }, "Remember(the printer)")
    expect("mark here as reception", { it is QueryResponseAgent.Command.Remember && it.name == "reception" }, "Remember(reception)")
    expect("load map office", { it is QueryResponseAgent.Command.LoadMap && it.name == "office" }, "LoadMap(office)")
    expect("use the lab map", { it is QueryResponseAgent.Command.LoadMap && it.name == "lab" }, "LoadMap(lab)")
    expect("which maps do I have", { it is QueryResponseAgent.Command.ListMaps }, "ListMaps")
    expect("what have you mapped", { it is QueryResponseAgent.Command.DescribeMap }, "DescribeMap")
    expect("is there a wall ahead", { it is QueryResponseAgent.Command.Find && it.label == "wall" }, "Find(wall)")
    expect("take me to my desk", { it is QueryResponseAgent.Command.GoTo }, "GoTo")
    expect("i am at the entrance", { it is QueryResponseAgent.Command.SetLocation }, "SetLocation")
    expect("stop", { it is QueryResponseAgent.Command.Stop }, "Stop")
    expect("what is around me", { it is QueryResponseAgent.Command.Describe }, "Describe")
    expect("tell me a joke", { it is QueryResponseAgent.Command.Unknown }, "Unknown -> goes to the free-talking assistant")
    expect("how is the weather today", { it is QueryResponseAgent.Command.Unknown }, "Unknown -> assistant")
    println(if (bad == 0) "ALL PARSE CHECKS PASSED" else "$bad FAILED"); System.exit(bad)
}
